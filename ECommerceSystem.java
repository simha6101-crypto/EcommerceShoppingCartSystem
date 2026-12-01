import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/**
 * E-Commerce Shopping Cart System
 * --------------------------------
 * 1. Product catalog management      (Product, ProductCatalog)
 * 2. Active cart session tracking    (ShoppingCart, CartItem, CartSessionManager)
 * 3. Tax calculation                 (TaxCalculator, CategoryTaxCalculator)
 * 4. Payment gateway simulation      (PaymentGateway + 3 implementations)
 * 5. Checkout orchestration          (CheckoutService, Order)
 * 6. Interactive web dashboard       (Embedded HttpServer + REST API)
 *
 * Run:  java ECommerceSystem.java          (menu mode)
 *       java ECommerceSystem.java demo     (automatic demo)
 *       java ECommerceSystem.java web      (interactive web dashboard on port 8080)
 */
public class ECommerceSystem {

    // ======================= CUSTOM EXCEPTIONS =======================
    static class ShopException extends Exception {
        ShopException(String msg) { super(msg); }
    }
    static class OutOfStockException extends ShopException {
        OutOfStockException(String msg) { super(msg); }
    }
    static class SessionExpiredException extends ShopException {
        SessionExpiredException(String msg) { super(msg); }
    }

    // ======================= UTILITY =======================
    static BigDecimal money(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }
    static String fmt(BigDecimal v) { return "Rs. " + v.setScale(2, RoundingMode.HALF_UP); }

    // ======================= PRODUCT =======================
    enum Category { ELECTRONICS, CLOTHING, GROCERY, BOOKS }

    static class Product {
        private final String id;
        private String name;
        private BigDecimal price;
        private int stock;
        private final Category category;

        Product(String id, String name, BigDecimal price, int stock, Category category) {
            this.id = id; this.name = name; this.price = price;
            this.stock = stock; this.category = category;
        }
        String getId() { return id; }
        String getName() { return name; }
        BigDecimal getPrice() { return price; }
        int getStock() { return stock; }
        Category getCategory() { return category; }
        void setPrice(BigDecimal p) { this.price = p; }
        void reduceStock(int q) { this.stock -= q; }
        void addStock(int q) { this.stock += q; }

        @Override public String toString() {
            return String.format("%-6s %-22s %-12s %12s  stock=%d",
                    id, name, category, fmt(price), stock);
        }
    }

    // ======================= PRODUCT CATALOG =======================
    static class ProductCatalog {
        private final Map<String, Product> products = new LinkedHashMap<>();

        void addProduct(Product p) throws ShopException {
            if (products.containsKey(p.getId()))
                throw new ShopException("Product ID already exists: " + p.getId());
            products.put(p.getId(), p);
        }
        void removeProduct(String id) throws ShopException {
            if (products.remove(id) == null) throw new ShopException("No such product: " + id);
        }
        Product getProduct(String id) throws ShopException {
            Product p = products.get(id);
            if (p == null) throw new ShopException("No such product: " + id);
            return p;
        }
        void restock(String id, int qty) throws ShopException { getProduct(id).addStock(qty); }

        List<Product> search(String keyword) {
            List<Product> result = new ArrayList<>();
            for (Product p : products.values())
                if (p.getName().toLowerCase().contains(keyword.toLowerCase())) result.add(p);
            return result;
        }
        Collection<Product> listAll() { return products.values(); }
    }

    // ======================= CART ITEM & CART =======================
    static class CartItem {
        private final Product product;
        private int quantity;
        CartItem(Product product, int quantity) { this.product = product; this.quantity = quantity; }
        Product getProduct() { return product; }
        int getQuantity() { return quantity; }
        void setQuantity(int q) { this.quantity = q; }
        BigDecimal lineTotal() { return product.getPrice().multiply(BigDecimal.valueOf(quantity)); }
    }

    static class ShoppingCart {
        private final String sessionId;
        private final String customerName;
        private final Map<String, CartItem> items = new LinkedHashMap<>();
        private final LocalDateTime createdAt = LocalDateTime.now();
        private LocalDateTime lastActive = LocalDateTime.now();
        private boolean checkedOut = false;

        ShoppingCart(String sessionId, String customerName) {
            this.sessionId = sessionId; this.customerName = customerName;
        }
        String getSessionId() { return sessionId; }
        String getCustomerName() { return customerName; }
        LocalDateTime getLastActive() { return lastActive; }
        LocalDateTime getCreatedAt() { return createdAt; }
        boolean isCheckedOut() { return checkedOut; }
        void markCheckedOut() { checkedOut = true; }
        void touch() { lastActive = LocalDateTime.now(); }
        void backdate(Duration d) { lastActive = lastActive.minus(d); } // used to simulate timeouts in demo
        Collection<CartItem> getItems() { return items.values(); }
        boolean isEmpty() { return items.isEmpty(); }

        void addItem(Product p, int qty) throws OutOfStockException {
            if (qty <= 0) throw new IllegalArgumentException("Quantity must be positive");
            CartItem existing = items.get(p.getId());
            int newQty = (existing == null ? 0 : existing.getQuantity()) + qty;
            if (newQty > p.getStock())
                throw new OutOfStockException("Only " + p.getStock() + " units of '" + p.getName() + "' in stock");
            if (existing == null) items.put(p.getId(), new CartItem(p, qty));
            else existing.setQuantity(newQty);
            touch();
        }
        void updateQuantity(String productId, int qty) throws ShopException {
            CartItem ci = items.get(productId);
            if (ci == null) throw new ShopException("Item not in cart: " + productId);
            if (qty <= 0) { items.remove(productId); }
            else if (qty > ci.getProduct().getStock())
                throw new OutOfStockException("Only " + ci.getProduct().getStock() + " in stock");
            else ci.setQuantity(qty);
            touch();
        }
        void removeItem(String productId) throws ShopException {
            if (items.remove(productId) == null) throw new ShopException("Item not in cart: " + productId);
            touch();
        }
        BigDecimal subtotal() {
            BigDecimal sum = BigDecimal.ZERO;
            for (CartItem ci : items.values()) sum = sum.add(ci.lineTotal());
            return sum;
        }
    }

    // ======================= CART SESSION MANAGER =======================
    static class CartSessionManager {
        private final Map<String, ShoppingCart> sessions = new LinkedHashMap<>();
        private final Duration timeout;
        private int counter = 1000;

        CartSessionManager(Duration timeout) { this.timeout = timeout; }

        ShoppingCart createSession(String customerName) {
            String id = "S" + (++counter);
            ShoppingCart cart = new ShoppingCart(id, customerName);
            sessions.put(id, cart);
            return cart;
        }
        ShoppingCart getSession(String id) throws ShopException {
            ShoppingCart cart = sessions.get(id);
            if (cart == null) throw new ShopException("Unknown session: " + id);
            if (isExpired(cart)) {
                sessions.remove(id);
                throw new SessionExpiredException("Session " + id + " expired due to inactivity");
            }
            return cart;
        }
        boolean isExpired(ShoppingCart c) {
            return Duration.between(c.getLastActive(), LocalDateTime.now()).compareTo(timeout) > 0;
        }
        /** Removes expired carts and returns how many were removed. */
        int cleanupExpired() {
            int before = sessions.size();
            sessions.values().removeIf(this::isExpired);
            return before - sessions.size();
        }
        void closeSession(String id) { sessions.remove(id); }
        Collection<ShoppingCart> activeSessions() { return sessions.values(); }
    }

    // ======================= TAX CALCULATION =======================
    interface TaxCalculator {
        BigDecimal calculateTax(Collection<CartItem> items);
    }

    /** Different categories carry different GST-style rates. */
    static class CategoryTaxCalculator implements TaxCalculator {
        private final Map<Category, BigDecimal> rates = new EnumMap<>(Category.class);
        CategoryTaxCalculator() {
            rates.put(Category.ELECTRONICS, new BigDecimal("0.18"));
            rates.put(Category.CLOTHING,    new BigDecimal("0.12"));
            rates.put(Category.GROCERY,     new BigDecimal("0.05"));
            rates.put(Category.BOOKS,       BigDecimal.ZERO);
        }
        BigDecimal rateFor(Category c) { return rates.get(c); }

        @Override public BigDecimal calculateTax(Collection<CartItem> items) {
            BigDecimal total = BigDecimal.ZERO;
            for (CartItem ci : items)
                total = total.add(ci.lineTotal().multiply(rates.get(ci.getProduct().getCategory())));
            return total.setScale(2, RoundingMode.HALF_UP);
        }
    }

    // ======================= PAYMENT GATEWAYS (SIMULATED) =======================
    static class PaymentResult {
        final boolean success; final String transactionId; final String message;
        PaymentResult(boolean success, String transactionId, String message) {
            this.success = success; this.transactionId = transactionId; this.message = message;
        }
    }

    interface PaymentGateway {
        String name();
        PaymentResult pay(BigDecimal amount, Map<String, String> details);
    }

    static class CreditCardGateway implements PaymentGateway {
        public String name() { return "Credit Card"; }
        public PaymentResult pay(BigDecimal amount, Map<String, String> d) {
            String card = d.getOrDefault("cardNumber", "");
            if (!card.matches("\\d{16}"))
                return new PaymentResult(false, null, "Invalid card number (need 16 digits)");
            if (card.endsWith("0000"))
                return new PaymentResult(false, null, "Card declined by bank");
            if (amount.compareTo(new BigDecimal("200000")) > 0)
                return new PaymentResult(false, null, "Amount exceeds card limit");
            return new PaymentResult(true, "CC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                    "Charged " + fmt(amount) + " to card ending " + card.substring(12));
        }
    }

    static class UpiGateway implements PaymentGateway {
        public String name() { return "UPI"; }
        public PaymentResult pay(BigDecimal amount, Map<String, String> d) {
            String upi = d.getOrDefault("upiId", "");
            if (!upi.matches("[\\w.\\-]+@[\\w]+"))
                return new PaymentResult(false, null, "Invalid UPI ID format");
            if (amount.compareTo(new BigDecimal("100000")) > 0)
                return new PaymentResult(false, null, "UPI per-transaction limit exceeded");
            return new PaymentResult(true, "UPI-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                    "Collected " + fmt(amount) + " from " + upi);
        }
    }

    static class WalletGateway implements PaymentGateway {
        private final Map<String, BigDecimal> balances = new HashMap<>();
        WalletGateway() {
            balances.put("alice", money(100000)); balances.put("bob", money(500));
        }
        public String name() { return "Wallet"; }
        Map<String, BigDecimal> getBalances() { return Collections.unmodifiableMap(balances); }
        public PaymentResult pay(BigDecimal amount, Map<String, String> d) {
            String user = d.getOrDefault("walletUser", "").toLowerCase();
            BigDecimal bal = balances.get(user);
            if (bal == null) return new PaymentResult(false, null, "Wallet not found");
            if (bal.compareTo(amount) < 0)
                return new PaymentResult(false, null, "Insufficient wallet balance (" + fmt(bal) + ")");
            balances.put(user, bal.subtract(amount));
            return new PaymentResult(true, "WAL-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                    "Debited " + fmt(amount) + ". New balance " + fmt(balances.get(user)));
        }
    }

    // ======================= ORDER =======================
    static class Order {
        static class OrderLine {
            final String productId, productName;
            final int quantity;
            final BigDecimal unitPrice, lineTotal;
            OrderLine(CartItem ci) {
                this.productId = ci.getProduct().getId();
                this.productName = ci.getProduct().getName();
                this.quantity = ci.getQuantity();
                this.unitPrice = ci.getProduct().getPrice();
                this.lineTotal = ci.lineTotal();
            }
        }
        final String orderId, customer, paymentMethod, transactionId, gatewayMessage;
        final BigDecimal subtotal, tax, total;
        final List<String> lines = new ArrayList<>();
        final List<OrderLine> orderLines = new ArrayList<>();
        final LocalDateTime time = LocalDateTime.now();

        Order(String orderId, ShoppingCart cart, BigDecimal tax, String method, String txn, String gatewayMessage) {
            this.orderId = orderId; this.customer = cart.getCustomerName();
            this.subtotal = cart.subtotal(); this.tax = tax;
            this.total = subtotal.add(tax);
            this.paymentMethod = method; this.transactionId = txn;
            this.gatewayMessage = gatewayMessage;
            for (CartItem ci : cart.getItems()) {
                orderLines.add(new OrderLine(ci));
                lines.add(String.format("  %-22s x%-3d %12s",
                        ci.getProduct().getName(), ci.getQuantity(), fmt(ci.lineTotal())));
            }
        }
        void printReceipt() {
            System.out.println("\n========== RECEIPT " + orderId + " ==========");
            System.out.println("Customer : " + customer);
            lines.forEach(System.out::println);
            System.out.println("  --------------------------------------------");
            System.out.printf("  %-28s %12s%n", "Subtotal", fmt(subtotal));
            System.out.printf("  %-28s %12s%n", "Tax", fmt(tax));
            System.out.printf("  %-28s %12s%n", "TOTAL", fmt(total));
            System.out.println("Paid via : " + paymentMethod + "  (Txn " + transactionId + ")");
            System.out.println("=============================================\n");
        }
    }

    // ======================= CHECKOUT SERVICE =======================
    static class CheckoutService {
        private final TaxCalculator taxCalculator;
        private final Map<String, PaymentGateway> gateways = new LinkedHashMap<>();
        private final List<Order> orders = new ArrayList<>();
        private int orderCounter = 5000;

        CheckoutService(TaxCalculator taxCalculator, PaymentGateway... gws) {
            this.taxCalculator = taxCalculator;
            for (PaymentGateway g : gws) gateways.put(g.name().toLowerCase(), g);
        }
        Set<String> availableGateways() { return gateways.keySet(); }
        List<Order> getOrders() { return orders; }

        Order checkout(ShoppingCart cart, String gatewayName, Map<String, String> details) throws ShopException {
            if (cart.isEmpty()) throw new ShopException("Cart is empty");
            if (cart.isCheckedOut()) throw new ShopException("Cart already checked out");
            PaymentGateway gw = gateways.get(gatewayName.toLowerCase());
            if (gw == null) throw new ShopException("Unknown payment method: " + gatewayName);

            // Re-validate stock right before payment (stock may have changed since adding)
            for (CartItem ci : cart.getItems())
                if (ci.getQuantity() > ci.getProduct().getStock())
                    throw new OutOfStockException("Stock changed for '" + ci.getProduct().getName() + "'");

            BigDecimal tax = taxCalculator.calculateTax(cart.getItems());
            BigDecimal total = cart.subtotal().add(tax);

            PaymentResult result = gw.pay(total, details);
            if (!result.success) throw new ShopException("Payment failed: " + result.message);

            // Payment OK -> commit: reduce stock, close cart, create order
            for (CartItem ci : cart.getItems()) ci.getProduct().reduceStock(ci.getQuantity());
            Order order = new Order("ORD" + (++orderCounter), cart, tax, gw.name(), result.transactionId, result.message);
            cart.markCheckedOut();
            orders.add(order);
            System.out.println("[Gateway] " + result.message);
            return order;
        }
    }

    // ======================= MAIN: DEMO + MENU + WEB =======================
    static final Duration SESSION_TIMEOUT = Duration.ofMinutes(15);
    static ProductCatalog catalog = new ProductCatalog();
    static CartSessionManager sessions = new CartSessionManager(SESSION_TIMEOUT);
    static CategoryTaxCalculator taxCalc = new CategoryTaxCalculator();
    static WalletGateway walletGateway = new WalletGateway();
    static CheckoutService checkout = new CheckoutService(taxCalc,
            new CreditCardGateway(), new UpiGateway(), walletGateway);

    static void resetSystem() throws ShopException {
        catalog = new ProductCatalog();
        sessions = new CartSessionManager(SESSION_TIMEOUT);
        taxCalc = new CategoryTaxCalculator();
        walletGateway = new WalletGateway();
        checkout = new CheckoutService(taxCalc,
                new CreditCardGateway(), new UpiGateway(), walletGateway);
        seedCatalog();
    }

    static void seedCatalog() throws ShopException {
        catalog.addProduct(new Product("P101", "Laptop", money(55000), 5, Category.ELECTRONICS));
        catalog.addProduct(new Product("P102", "Headphones", money(2500), 20, Category.ELECTRONICS));
        catalog.addProduct(new Product("P201", "T-Shirt", money(799), 50, Category.CLOTHING));
        catalog.addProduct(new Product("P202", "Jeans", money(1999), 30, Category.CLOTHING));
        catalog.addProduct(new Product("P301", "Rice 5kg", money(450), 100, Category.GROCERY));
        catalog.addProduct(new Product("P401", "Java Programming Book", money(650), 15, Category.BOOKS));
    }

    public static void main(String[] args) throws Exception {
        seedCatalog();
        if (args.length > 0 && args[0].equalsIgnoreCase("demo")) runDemo();
        else if (args.length > 0 && args[0].equalsIgnoreCase("web")) {
            int port = args.length > 1 ? Integer.parseInt(args[1]) : resolvePort();
            runWebServer(port);
        } else runMenu();
    }

    static int resolvePort() {
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.isBlank()) {
            try { return Integer.parseInt(envPort.trim()); } catch (NumberFormatException ignored) {}
        }
        return 8080;
    }

    // ---------- Automatic demo (great for showing your lecturer) ----------
    static void runDemo() throws Exception {
        System.out.println("### 1. CATALOG ###");
        catalog.listAll().forEach(System.out::println);

        System.out.println("\n### 2. CART SESSION ###");
        ShoppingCart cart = sessions.createSession("Alice");
        System.out.println("Created session " + cart.getSessionId() + " for Alice");
        cart.addItem(catalog.getProduct("P101"), 1);
        cart.addItem(catalog.getProduct("P201"), 2);
        cart.addItem(catalog.getProduct("P401"), 1);
        System.out.println("Subtotal: " + fmt(cart.subtotal()));
        System.out.println("Tax     : " + fmt(taxCalc.calculateTax(cart.getItems())));

        System.out.println("\n### 3. ERROR HANDLING ###");
        try { cart.addItem(catalog.getProduct("P101"), 10); }
        catch (OutOfStockException e) { System.out.println("Caught: " + e.getMessage()); }

        System.out.println("\n### 4. FAILED PAYMENT (declined card) ###");
        try {
            checkout.checkout(cart, "credit card", Map.of("cardNumber", "4111111111110000"));
        } catch (ShopException e) { System.out.println("Caught: " + e.getMessage()); }

        System.out.println("\n### 5. SUCCESSFUL PAYMENT (wallet) ###");
        Order o = checkout.checkout(cart, "wallet", Map.of("walletUser", "alice"));
        o.printReceipt();
        System.out.println("Laptop stock after sale: " + catalog.getProduct("P101").getStock());

        System.out.println("### 6. SESSION EXPIRY ###");
        ShoppingCart idle = sessions.createSession("Bob");
        idle.backdate(Duration.ofMinutes(30));
        System.out.println("Active before cleanup: " + sessions.activeSessions().size());
        System.out.println("Expired removed      : " + sessions.cleanupExpired());
        System.out.println("Active after cleanup : " + sessions.activeSessions().size());
    }

    // ---------- Interactive console menu ----------
    static void runMenu() {
        Scanner sc = new Scanner(System.in);
        ShoppingCart cart = null;
        while (true) {
            System.out.println("\n===== E-COMMERCE SYSTEM =====");
            System.out.println("1. View catalog        2. Search product      3. Start new cart session");
            System.out.println("4. Add item to cart    5. Update quantity     6. Remove item");
            System.out.println("7. View cart + tax     8. Checkout            9. Active sessions");
            System.out.println("10. Admin: restock     11. Admin: add product 0. Exit");
            System.out.print("Choice: ");
            String choice = sc.nextLine().trim();
            try {
                switch (choice) {
                    case "1": catalog.listAll().forEach(System.out::println); break;
                    case "2":
                        System.out.print("Keyword: ");
                        List<Product> found = catalog.search(sc.nextLine());
                        if (found.isEmpty()) System.out.println("No matches.");
                        found.forEach(System.out::println);
                        break;
                    case "3":
                        System.out.print("Customer name: ");
                        cart = sessions.createSession(sc.nextLine());
                        System.out.println("Session started: " + cart.getSessionId());
                        break;
                    case "4":
                        cart = requireCart(cart);
                        System.out.print("Product ID: "); String pid = sc.nextLine().trim();
                        System.out.print("Quantity: ");   int q = Integer.parseInt(sc.nextLine().trim());
                        cart.addItem(catalog.getProduct(pid), q);
                        System.out.println("Added.");
                        break;
                    case "5":
                        cart = requireCart(cart);
                        System.out.print("Product ID: "); String uid = sc.nextLine().trim();
                        System.out.print("New quantity (0 removes): ");
                        cart.updateQuantity(uid, Integer.parseInt(sc.nextLine().trim()));
                        System.out.println("Updated.");
                        break;
                    case "6":
                        cart = requireCart(cart);
                        System.out.print("Product ID: ");
                        cart.removeItem(sc.nextLine().trim());
                        System.out.println("Removed.");
                        break;
                    case "7": cart = requireCart(cart); showCart(cart); break;
                    case "8":
                        cart = requireCart(cart);
                        showCart(cart);
                        System.out.println("Payment methods: " + checkout.availableGateways());
                        System.out.print("Method: "); String method = sc.nextLine().trim();
                        Map<String, String> details = new HashMap<>();
                        if (method.equalsIgnoreCase("credit card")) {
                            System.out.print("16-digit card number: "); details.put("cardNumber", sc.nextLine().trim());
                        } else if (method.equalsIgnoreCase("upi")) {
                            System.out.print("UPI ID (e.g. name@bank): "); details.put("upiId", sc.nextLine().trim());
                        } else if (method.equalsIgnoreCase("wallet")) {
                            System.out.print("Wallet user (alice/bob): "); details.put("walletUser", sc.nextLine().trim());
                        }
                        checkout.checkout(cart, method, details).printReceipt();
                        sessions.closeSession(cart.getSessionId());
                        cart = null;
                        break;
                    case "9":
                        int expired = sessions.cleanupExpired();
                        System.out.println("(Removed " + expired + " expired sessions)");
                        for (ShoppingCart c : sessions.activeSessions())
                            System.out.printf("%s  %-10s items=%d  last active %s%n", c.getSessionId(),
                                    c.getCustomerName(), c.getItems().size(), c.getLastActive().withNano(0));
                        break;
                    case "10":
                        System.out.print("Product ID: "); String rid = sc.nextLine().trim();
                        System.out.print("Add quantity: ");
                        catalog.restock(rid, Integer.parseInt(sc.nextLine().trim()));
                        System.out.println("Restocked.");
                        break;
                    case "11":
                        System.out.print("ID: "); String nid = sc.nextLine().trim();
                        System.out.print("Name: "); String nn = sc.nextLine().trim();
                        System.out.print("Price: "); double pr = Double.parseDouble(sc.nextLine().trim());
                        System.out.print("Stock: "); int st = Integer.parseInt(sc.nextLine().trim());
                        System.out.print("Category " + Arrays.toString(Category.values()) + ": ");
                        Category cat = Category.valueOf(sc.nextLine().trim().toUpperCase());
                        catalog.addProduct(new Product(nid, nn, money(pr), st, cat));
                        System.out.println("Product added.");
                        break;
                    case "0": System.out.println("Goodbye!"); return;
                    default: System.out.println("Invalid choice.");
                }
            } catch (ShopException e) {
                System.out.println("Error: " + e.getMessage());
                if (e instanceof SessionExpiredException) cart = null;
            } catch (NumberFormatException e) {
                System.out.println("Error: please enter a valid number.");
            } catch (IllegalArgumentException e) {
                System.out.println("Error: " + e.getMessage());
            }
        }
    }

    static ShoppingCart requireCart(ShoppingCart cart) throws ShopException {
        if (cart == null) throw new ShopException("Start a cart session first (option 3)");
        return sessions.getSession(cart.getSessionId()); // also checks expiry
    }

    static void showCart(ShoppingCart cart) {
        if (cart.isEmpty()) { System.out.println("Cart is empty."); return; }
        System.out.println("\nCart " + cart.getSessionId() + " (" + cart.getCustomerName() + ")");
        for (CartItem ci : cart.getItems())
            System.out.printf("  %-6s %-22s x%-3d @ %10s = %12s  (tax %.0f%%)%n",
                    ci.getProduct().getId(), ci.getProduct().getName(), ci.getQuantity(),
                    fmt(ci.getProduct().getPrice()), fmt(ci.lineTotal()),
                    taxCalc.rateFor(ci.getProduct().getCategory()).doubleValue() * 100);
        BigDecimal tax = taxCalc.calculateTax(cart.getItems());
        System.out.println("  Subtotal: " + fmt(cart.subtotal()));
        System.out.println("  Tax     : " + fmt(tax));
        System.out.println("  TOTAL   : " + fmt(cart.subtotal().add(tax)));
    }

    // ======================= WEB DASHBOARD SERVER =======================
    private static final Object WEB_LOCK = new Object();

    static void runWebServer(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", ECommerceSystem::handleStatic);
        server.createContext("/api/state", ex -> handleApi(ex, "GET", body -> stateJson()));
        server.createContext("/api/sessions/cleanup", ex -> handleApi(ex, "POST", body -> {
            int removed = sessions.cleanupExpired();
            return "{\"ok\":true,\"removed\":" + removed + ",\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/sessions/expire", ex -> handleApi(ex, "POST", body -> {
            String sid = reqStr(body, "sessionId");
            ShoppingCart target = null;
            for (ShoppingCart c : sessions.activeSessions()) {
                if (c.getSessionId().equals(sid)) { target = c; break; }
            }
            if (target == null) throw new ShopException("Unknown session: " + sid);
            target.backdate(Duration.ofMinutes(30));
            return "{\"ok\":true,\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/sessions/close", ex -> handleApi(ex, "POST", body -> {
            String sid = reqStr(body, "sessionId");
            sessions.closeSession(sid);
            return "{\"ok\":true,\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/sessions", ex -> handleApi(ex, "POST", body -> {
            String name = reqStr(body, "customerName");
            ShoppingCart cart = sessions.createSession(name);
            return "{\"ok\":true,\"sessionId\":" + jstr(cart.getSessionId()) + ",\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/cart/add", ex -> handleApi(ex, "POST", body -> {
            ShoppingCart cart = sessions.getSession(reqStr(body, "sessionId"));
            Product p = catalog.getProduct(reqStr(body, "productId"));
            cart.addItem(p, reqInt(body, "quantity"));
            return "{\"ok\":true,\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/cart/update", ex -> handleApi(ex, "POST", body -> {
            ShoppingCart cart = sessions.getSession(reqStr(body, "sessionId"));
            cart.updateQuantity(reqStr(body, "productId"), reqInt(body, "quantity"));
            return "{\"ok\":true,\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/cart/remove", ex -> handleApi(ex, "POST", body -> {
            ShoppingCart cart = sessions.getSession(reqStr(body, "sessionId"));
            cart.removeItem(reqStr(body, "productId"));
            return "{\"ok\":true,\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/checkout", ex -> handleApi(ex, "POST", body -> {
            String sid = reqStr(body, "sessionId");
            ShoppingCart cart = sessions.getSession(sid);
            String gw = reqStr(body, "gateway");
            Map<String, String> details = asStringMap(body.get("details"));
            Order order = checkout.checkout(cart, gw, details);
            sessions.closeSession(sid);
            return "{\"ok\":true,\"order\":" + orderJson(order) + ",\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/products/restock", ex -> handleApi(ex, "POST", body -> {
            String id = reqStr(body, "id");
            int qty = reqInt(body, "quantity");
            if (qty <= 0) throw new IllegalArgumentException("Restock quantity must be positive");
            catalog.restock(id, qty);
            return "{\"ok\":true,\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/products", ex -> handleApi(ex, "POST", body -> {
            String id = reqStr(body, "id").toUpperCase();
            String name = reqStr(body, "name");
            double price = reqDouble(body, "price");
            int stock = reqInt(body, "stock");
            if (price < 0) throw new IllegalArgumentException("Price cannot be negative");
            if (stock < 0) throw new IllegalArgumentException("Stock cannot be negative");
            Category cat = Category.valueOf(reqStr(body, "category").toUpperCase());
            catalog.addProduct(new Product(id, name, money(price), stock, cat));
            return "{\"ok\":true,\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/demo", ex -> handleApi(ex, "POST", body -> {
            resetSystem();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            PrintStream oldOut = System.out;
            try (PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8)) {
                System.setOut(ps);
                runDemo();
            } finally {
                System.setOut(oldOut);
            }
            String log = baos.toString(StandardCharsets.UTF_8);
            return "{\"ok\":true,\"log\":" + jstr(log) + ",\"state\":" + stateJson() + "}";
        }));
        server.createContext("/api/reset", ex -> handleApi(ex, "POST", body -> {
            resetSystem();
            return "{\"ok\":true,\"state\":" + stateJson() + "}";
        }));

        server.setExecutor(null);
        server.start();
        System.out.println("E-Commerce Dashboard running at http://localhost:" + port);
    }

    @FunctionalInterface
    interface ApiHandler {
        String handle(Map<String, Object> body) throws Exception;
    }

    static void handleStatic(HttpExchange ex) throws IOException {
        try {
            if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
                sendText(ex, 405, "text/plain; charset=utf-8", "Method Not Allowed");
                return;
            }
            String path = ex.getRequestURI().getPath();
            if ("/".equals(path) || "/index.html".equals(path)) {
                Path html = resolveDashboardPath();
                if (html == null || !Files.exists(html)) {
                    sendText(ex, 404, "text/plain; charset=utf-8", "web/index.html not found");
                    return;
                }
                byte[] bytes = Files.readAllBytes(html);
                ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                ex.sendResponseHeaders(200, bytes.length);
                ex.getResponseBody().write(bytes);
                return;
            }
            sendText(ex, 404, "text/plain; charset=utf-8", "Not Found");
        } finally {
            ex.close();
        }
    }

    static Path resolveDashboardPath() {
        Path direct = Path.of("web", "index.html");
        if (Files.exists(direct)) return direct;
        try {
            Path base = Path.of(ECommerceSystem.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path parent = Files.isDirectory(base) ? base : base.getParent();
            if (parent != null) {
                Path candidate = parent.resolve("web").resolve("index.html");
                if (Files.exists(candidate)) return candidate;
            }
        } catch (Exception ignored) {}
        return null;
    }

    static void handleApi(HttpExchange ex, String expectedMethod, ApiHandler handler) throws IOException {
        try {
            if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
                ex.sendResponseHeaders(204, -1);
                return;
            }
            if (!expectedMethod.equalsIgnoreCase(ex.getRequestMethod())) {
                sendText(ex, 405, "application/json; charset=utf-8", "{\"ok\":false,\"error\":\"Method not allowed\"}");
                return;
            }
            String raw = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, Object> body = raw.isBlank() ? Collections.emptyMap() : parseJsonObject(raw);
            String json;
            synchronized (WEB_LOCK) {
                json = handler.handle(body);
            }
            sendText(ex, 200, "application/json; charset=utf-8", json);
        } catch (SessionExpiredException e) {
            sendText(ex, 400, "application/json; charset=utf-8",
                    "{\"ok\":false,\"expired\":true,\"error\":" + jstr(e.getMessage()) + "}");
        } catch (ShopException | IllegalArgumentException e) {
            sendText(ex, 400, "application/json; charset=utf-8",
                    "{\"ok\":false,\"error\":" + jstr(e.getMessage()) + "}");
        } catch (Exception e) {
            sendText(ex, 500, "application/json; charset=utf-8",
                    "{\"ok\":false,\"error\":" + jstr("Server error: " + e.getMessage()) + "}");
        } finally {
            ex.close();
        }
    }

    static void sendText(HttpExchange ex, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
    }

    // ---------- JSON Serialization ----------
    static String stateJson() {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("{");

        sb.append("\"categories\":[");
        Category[] cats = Category.values();
        for (int i = 0; i < cats.length; i++) {
            if (i > 0) sb.append(",");
            Category c = cats[i];
            sb.append("{\"name\":").append(jstr(c.name()))
              .append(",\"taxRate\":").append(taxCalc.rateFor(c).toPlainString()).append("}");
        }
        sb.append("],");

        int totalStock = 0;
        sb.append("\"products\":[");
        boolean first = true;
        for (Product p : catalog.listAll()) {
            if (!first) sb.append(",");
            first = false;
            totalStock += p.getStock();
            sb.append("{\"id\":").append(jstr(p.getId()))
              .append(",\"name\":").append(jstr(p.getName()))
              .append(",\"price\":").append(p.getPrice().toPlainString())
              .append(",\"stock\":").append(p.getStock())
              .append(",\"category\":").append(jstr(p.getCategory().name()))
              .append(",\"taxRate\":").append(taxCalc.rateFor(p.getCategory()).toPlainString())
              .append("}");
        }
        sb.append("],");

        sb.append("\"sessions\":[");
        first = true;
        int activeCount = 0;
        for (ShoppingCart c : sessions.activeSessions()) {
            if (!first) sb.append(",");
            first = false;
            boolean expired = sessions.isExpired(c);
            if (!expired) activeCount++;
            BigDecimal tax = taxCalc.calculateTax(c.getItems());
            BigDecimal total = c.subtotal().add(tax);
            long inactiveSec = Math.max(0, Duration.between(c.getLastActive(), LocalDateTime.now()).getSeconds());
            sb.append("{\"sessionId\":").append(jstr(c.getSessionId()))
              .append(",\"customerName\":").append(jstr(c.getCustomerName()))
              .append(",\"createdAt\":").append(jstr(c.getCreatedAt().withNano(0).toString()))
              .append(",\"lastActive\":").append(jstr(c.getLastActive().withNano(0).toString()))
              .append(",\"inactiveSeconds\":").append(inactiveSec)
              .append(",\"expired\":").append(expired)
              .append(",\"checkedOut\":").append(c.isCheckedOut())
              .append(",\"subtotal\":").append(c.subtotal().toPlainString())
              .append(",\"tax\":").append(tax.toPlainString())
              .append(",\"total\":").append(total.toPlainString())
              .append(",\"items\":[");
            boolean firstItem = true;
            for (CartItem ci : c.getItems()) {
                if (!firstItem) sb.append(",");
                firstItem = false;
                Product p = ci.getProduct();
                sb.append("{\"productId\":").append(jstr(p.getId()))
                  .append(",\"name\":").append(jstr(p.getName()))
                  .append(",\"category\":").append(jstr(p.getCategory().name()))
                  .append(",\"unitPrice\":").append(p.getPrice().toPlainString())
                  .append(",\"quantity\":").append(ci.getQuantity())
                  .append(",\"stock\":").append(p.getStock())
                  .append(",\"taxRate\":").append(taxCalc.rateFor(p.getCategory()).toPlainString())
                  .append(",\"lineTotal\":").append(ci.lineTotal().toPlainString())
                  .append("}");
            }
            sb.append("]}");
        }
        sb.append("],");

        BigDecimal revenue = BigDecimal.ZERO;
        sb.append("\"orders\":[");
        List<Order> orders = checkout.getOrders();
        for (int i = orders.size() - 1; i >= 0; i--) {
            if (i < orders.size() - 1) sb.append(",");
            Order o = orders.get(i);
            revenue = revenue.add(o.total);
            sb.append(orderJson(o));
        }
        sb.append("],");

        sb.append("\"gateways\":[");
        first = true;
        for (String gw : checkout.availableGateways()) {
            if (!first) sb.append(",");
            first = false;
            sb.append(jstr(gw));
        }
        sb.append("],");

        sb.append("\"walletBalances\":{");
        first = true;
        for (Map.Entry<String, BigDecimal> e : walletGateway.getBalances().entrySet()) {
            if (!first) sb.append(",");
            first = false;
            sb.append(jstr(e.getKey())).append(":").append(e.getValue().toPlainString());
        }
        sb.append("},");

        sb.append("\"timeoutMinutes\":").append(SESSION_TIMEOUT.toMinutes()).append(",");
        sb.append("\"stats\":{")
          .append("\"productCount\":").append(catalog.listAll().size())
          .append(",\"totalStock\":").append(totalStock)
          .append(",\"activeSessionCount\":").append(activeCount)
          .append(",\"totalSessionCount\":").append(sessions.activeSessions().size())
          .append(",\"orderCount\":").append(orders.size())
          .append(",\"revenue\":").append(revenue.setScale(2, RoundingMode.HALF_UP).toPlainString())
          .append("}");

        sb.append("}");
        return sb.toString();
    }

    static String orderJson(Order o) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"orderId\":").append(jstr(o.orderId))
          .append(",\"customer\":").append(jstr(o.customer))
          .append(",\"paymentMethod\":").append(jstr(o.paymentMethod))
          .append(",\"transactionId\":").append(jstr(o.transactionId))
          .append(",\"gatewayMessage\":").append(jstr(o.gatewayMessage == null ? "" : o.gatewayMessage))
          .append(",\"subtotal\":").append(o.subtotal.toPlainString())
          .append(",\"tax\":").append(o.tax.toPlainString())
          .append(",\"total\":").append(o.total.toPlainString())
          .append(",\"time\":").append(jstr(o.time.withNano(0).toString()))
          .append(",\"lines\":[");
        for (int i = 0; i < o.orderLines.size(); i++) {
            if (i > 0) sb.append(",");
            Order.OrderLine ol = o.orderLines.get(i);
            sb.append("{\"productId\":").append(jstr(ol.productId))
              .append(",\"productName\":").append(jstr(ol.productName))
              .append(",\"quantity\":").append(ol.quantity)
              .append(",\"unitPrice\":").append(ol.unitPrice.toPlainString())
              .append(",\"lineTotal\":").append(ol.lineTotal.toPlainString())
              .append("}");
        }
        sb.append("]}");
        return sb.toString();
    }

    static String jstr(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
            }
        }
        sb.append('"');
        return sb.toString();
    }

    // ---------- Minimal JSON Parser ----------
    static String reqStr(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) throw new IllegalArgumentException("Missing field: " + key);
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) throw new IllegalArgumentException("Field cannot be empty: " + key);
        return s;
    }

    static int reqInt(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) throw new IllegalArgumentException("Missing field: " + key);
        if (v instanceof Number) return ((Number) v).intValue();
        return Integer.parseInt(String.valueOf(v).trim());
    }

    static double reqDouble(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) throw new IllegalArgumentException("Missing field: " + key);
        if (v instanceof Number) return ((Number) v).doubleValue();
        return Double.parseDouble(String.valueOf(v).trim());
    }

    @SuppressWarnings("unchecked")
    static Map<String, String> asStringMap(Object o) {
        Map<String, String> out = new HashMap<>();
        if (o instanceof Map<?, ?>) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                if (e.getKey() != null && e.getValue() != null)
                    out.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()).trim());
            }
        }
        return out;
    }

    static Map<String, Object> parseJsonObject(String json) {
        JsonParser p = new JsonParser(json);
        Object v = p.parseValue();
        if (!(v instanceof Map)) throw new IllegalArgumentException("Expected JSON object");
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) v;
        return map;
    }

    static final class JsonParser {
        private final String s;
        private int pos = 0;

        JsonParser(String s) { this.s = s; }

        void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }

        Object parseValue() {
            skipWs();
            if (pos >= s.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            char c = s.charAt(pos);
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (c == '"') return parseString();
            if (c == 't' || c == 'f') return parseBoolean();
            if (c == 'n') return parseNull();
            if (c == '-' || Character.isDigit(c)) return parseNumber();
            throw new IllegalArgumentException("Unexpected character in JSON at " + pos);
        }

        Map<String, Object> parseObject() {
            pos++; // '{'
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') { pos++; return map; }
            while (pos < s.length()) {
                skipWs();
                String key = parseString();
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != ':') throw new IllegalArgumentException("Expected ':'");
                pos++;
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') { pos++; continue; }
                if (pos < s.length() && s.charAt(pos) == '}') { pos++; return map; }
                throw new IllegalArgumentException("Expected ',' or '}' in JSON object");
            }
            throw new IllegalArgumentException("Unterminated JSON object");
        }

        List<Object> parseArray() {
            pos++; // '['
            List<Object> list = new ArrayList<>();
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') { pos++; return list; }
            while (pos < s.length()) {
                list.add(parseValue());
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') { pos++; continue; }
                if (pos < s.length() && s.charAt(pos) == ']') { pos++; return list; }
                throw new IllegalArgumentException("Expected ',' or ']' in JSON array");
            }
            throw new IllegalArgumentException("Unterminated JSON array");
        }

        String parseString() {
            if (pos >= s.length() || s.charAt(pos) != '"') throw new IllegalArgumentException("Expected string");
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= s.length()) throw new IllegalArgumentException("Bad escape");
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            String hex = s.substring(pos, pos + 4);
                            sb.append((char) Integer.parseInt(hex, 16));
                            pos += 4;
                            break;
                        default: throw new IllegalArgumentException("Unknown escape: \\" + esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string");
        }

        Boolean parseBoolean() {
            if (s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            throw new IllegalArgumentException("Invalid boolean");
        }

        Object parseNull() {
            if (s.startsWith("null", pos)) { pos += 4; return null; }
            throw new IllegalArgumentException("Invalid null");
        }

        Number parseNumber() {
            int start = pos;
            if (s.charAt(pos) == '-') pos++;
            while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            boolean isDecimal = false;
            if (pos < s.length() && s.charAt(pos) == '.') {
                isDecimal = true;
                pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                isDecimal = true;
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            String num = s.substring(start, pos);
            return isDecimal ? Double.parseDouble(num) : Long.parseLong(num);
        }
    }
}
