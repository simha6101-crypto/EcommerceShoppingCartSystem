import java.math.BigDecimal;
import java.math.RoundingMode;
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
 *
 * Run:  java ECommerceSystem.java          (menu mode)
 *       java ECommerceSystem.java demo     (automatic demo)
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
        final String orderId, customer, paymentMethod, transactionId;
        final BigDecimal subtotal, tax, total;
        final List<String> lines = new ArrayList<>();
        final LocalDateTime time = LocalDateTime.now();

        Order(String orderId, ShoppingCart cart, BigDecimal tax, String method, String txn) {
            this.orderId = orderId; this.customer = cart.getCustomerName();
            this.subtotal = cart.subtotal(); this.tax = tax;
            this.total = subtotal.add(tax);
            this.paymentMethod = method; this.transactionId = txn;
            for (CartItem ci : cart.getItems())
                lines.add(String.format("  %-22s x%-3d %12s",
                        ci.getProduct().getName(), ci.getQuantity(), fmt(ci.lineTotal())));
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
            Order order = new Order("ORD" + (++orderCounter), cart, tax, gw.name(), result.transactionId);
            cart.markCheckedOut();
            orders.add(order);
            System.out.println("[Gateway] " + result.message);
            return order;
        }
    }

    // ======================= MAIN: DEMO + MENU =======================
    static ProductCatalog catalog = new ProductCatalog();
    static CartSessionManager sessions = new CartSessionManager(Duration.ofMinutes(15));
    static CategoryTaxCalculator taxCalc = new CategoryTaxCalculator();
    static CheckoutService checkout = new CheckoutService(taxCalc,
            new CreditCardGateway(), new UpiGateway(), new WalletGateway());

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
        else runMenu();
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
}
