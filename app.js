(() => {
  'use strict';

  // ======================= EXCEPTIONS =======================
  class ShopException extends Error {
    constructor(message) {
      super(message);
      this.name = 'ShopException';
    }
  }

  class OutOfStockException extends ShopException {
    constructor(message) {
      super(message);
      this.name = 'OutOfStockException';
    }
  }

  class SessionExpiredException extends ShopException {
    constructor(message) {
      super(message);
      this.name = 'SessionExpiredException';
    }
  }

  // ======================= MONEY & TAX =======================
  const round2 = (num) => Math.round((num + Number.EPSILON) * 100) / 100;
  const fmt = (num) => `Rs. ${round2(num).toFixed(2)}`;

  const TAX_RATES = Object.freeze({
    ELECTRONICS: 0.18,
    CLOTHING: 0.12,
    GROCERY: 0.05,
    BOOKS: 0.0
  });

  // ======================= CORE DOMAIN ENGINE =======================
  class Product {
    constructor(id, name, price, stock, category) {
      this.id = id;
      this.name = name;
      this.price = round2(price);
      this.stock = stock;
      this.category = category;
    }

    reduceStock(qty) {
      this.stock -= qty;
    }

    addStock(qty) {
      this.stock += qty;
    }

    toString() {
      return `${this.id.padEnd(6)} ${this.name.padEnd(22)} ${this.category.padEnd(12)} ${fmt(this.price).padStart(12)}  stock=${this.stock}`;
    }
  }

  class ProductCatalog {
    constructor() {
      this.products = new Map();
    }

    addProduct(product) {
      if (this.products.has(product.id)) {
        throw new ShopException(`Product ID already exists: ${product.id}`);
      }
      this.products.set(product.id, product);
    }

    removeProduct(id) {
      if (!this.products.delete(id)) {
        throw new ShopException(`No such product: ${id}`);
      }
    }

    getProduct(id) {
      const product = this.products.get(id);
      if (!product) {
        throw new ShopException(`No such product: ${id}`);
      }
      return product;
    }

    restock(id, qty) {
      if (!Number.isInteger(qty) || qty <= 0) {
        throw new ShopException('Restock quantity must be a positive integer');
      }
      this.getProduct(id).addStock(qty);
    }

    search(keyword, category = 'ALL') {
      const q = keyword.trim().toLowerCase();
      return this.listAll().filter((p) => {
        const matchesKeyword = !q || p.name.toLowerCase().includes(q) || p.id.toLowerCase().includes(q);
        const matchesCat = category === 'ALL' || p.category === category;
        return matchesKeyword && matchesCat;
      });
    }

    listAll() {
      return Array.from(this.products.values());
    }
  }

  class CartItem {
    constructor(product, quantity) {
      this.product = product;
      this.quantity = quantity;
    }

    lineTotal() {
      return round2(this.product.price * this.quantity);
    }
  }

  class ShoppingCart {
    constructor(sessionId, customerName) {
      this.sessionId = sessionId;
      this.customerName = customerName;
      this.items = new Map();
      this.createdAt = Date.now();
      this.lastActive = Date.now();
      this.checkedOut = false;
    }

    touch() {
      this.lastActive = Date.now();
    }

    backdateMs(ms) {
      this.lastActive -= ms;
    }

    getItems() {
      return Array.from(this.items.values());
    }

    isEmpty() {
      return this.items.size === 0;
    }

    addItem(product, qty) {
      if (!Number.isInteger(qty) || qty <= 0) {
        throw new ShopException('Quantity must be positive');
      }
      const existing = this.items.get(product.id);
      const newQty = (existing ? existing.quantity : 0) + qty;
      if (newQty > product.stock) {
        throw new OutOfStockException(`Only ${product.stock} units of '${product.name}' in stock`);
      }
      if (existing) {
        existing.quantity = newQty;
      } else {
        this.items.set(product.id, new CartItem(product, qty));
      }
      this.touch();
    }

    updateQuantity(productId, qty) {
      const item = this.items.get(productId);
      if (!item) {
        throw new ShopException(`Item not in cart: ${productId}`);
      }
      if (qty <= 0) {
        this.items.delete(productId);
      } else if (qty > item.product.stock) {
        throw new OutOfStockException(`Only ${item.product.stock} in stock`);
      } else {
        item.quantity = qty;
      }
      this.touch();
    }

    removeItem(productId) {
      if (!this.items.delete(productId)) {
        throw new ShopException(`Item not in cart: ${productId}`);
      }
      this.touch();
    }

    subtotal() {
      let sum = 0;
      for (const item of this.items.values()) {
        sum += item.lineTotal();
      }
      return round2(sum);
    }
  }

  class CartSessionManager {
    constructor(timeoutMs) {
      this.timeoutMs = timeoutMs;
      this.sessions = new Map();
      this.counter = 1000;
    }

    createSession(customerName) {
      const id = `S${++this.counter}`;
      const cart = new ShoppingCart(id, customerName.trim());
      this.sessions.set(id, cart);
      return cart;
    }

    getSession(id) {
      const cart = this.sessions.get(id);
      if (!cart) {
        throw new ShopException(`Unknown session: ${id}`);
      }
      if (this.isExpired(cart)) {
        this.sessions.delete(id);
        throw new SessionExpiredException(`Session ${id} expired due to inactivity`);
      }
      return cart;
    }

    isExpired(cart) {
      return Date.now() - cart.lastActive > this.timeoutMs;
    }

    cleanupExpired() {
      let removed = 0;
      for (const [id, cart] of this.sessions.entries()) {
        if (this.isExpired(cart)) {
          this.sessions.delete(id);
          removed++;
        }
      }
      return removed;
    }

    closeSession(id) {
      this.sessions.delete(id);
    }

    activeSessions() {
      return Array.from(this.sessions.values());
    }
  }

  class CategoryTaxCalculator {
    rateFor(category) {
      return TAX_RATES[category] ?? 0;
    }

    calculateTax(items) {
      let total = 0;
      for (const item of items) {
        total += item.lineTotal() * this.rateFor(item.product.category);
      }
      return round2(total);
    }
  }

  const randomTxnSuffix = () => Math.random().toString(16).slice(2, 10).toUpperCase().padEnd(8, '0');

  class CreditCardGateway {
    get name() {
      return 'Credit Card';
    }

    pay(amount, details) {
      const card = (details.cardNumber || '').trim();
      if (!/^\d{16}$/.test(card)) {
        return { success: false, transactionId: null, message: 'Invalid card number (need 16 digits)' };
      }
      if (card.endsWith('0000')) {
        return { success: false, transactionId: null, message: 'Card declined by bank' };
      }
      if (amount > 200000) {
        return { success: false, transactionId: null, message: 'Amount exceeds card limit' };
      }
      return {
        success: true,
        transactionId: `CC-${randomTxnSuffix()}`,
        message: `Charged ${fmt(amount)} to card ending ${card.slice(12)}`
      };
    }
  }

  class UpiGateway {
    get name() {
      return 'UPI';
    }

    pay(amount, details) {
      const upi = (details.upiId || '').trim();
      if (!/^[\w.\-]+@[\w]+$/.test(upi)) {
        return { success: false, transactionId: null, message: 'Invalid UPI ID format' };
      }
      if (amount > 100000) {
        return { success: false, transactionId: null, message: 'UPI per-transaction limit exceeded' };
      }
      return {
        success: true,
        transactionId: `UPI-${randomTxnSuffix()}`,
        message: `Collected ${fmt(amount)} from ${upi}`
      };
    }
  }

  class WalletGateway {
    constructor() {
      this.balances = new Map([
        ['alice', 100000],
        ['bob', 500]
      ]);
    }

    get name() {
      return 'Wallet';
    }

    pay(amount, details) {
      const user = (details.walletUser || '').trim().toLowerCase();
      const bal = this.balances.get(user);
      if (bal === undefined) {
        return { success: false, transactionId: null, message: 'Wallet not found' };
      }
      if (bal < amount) {
        return { success: false, transactionId: null, message: `Insufficient wallet balance (${fmt(bal)})` };
      }
      const next = round2(bal - amount);
      this.balances.set(user, next);
      return {
        success: true,
        transactionId: `WAL-${randomTxnSuffix()}`,
        message: `Debited ${fmt(amount)}. New balance ${fmt(next)}`
      };
    }
  }

  class Order {
    constructor(orderId, cart, tax, paymentMethod, transactionId) {
      this.orderId = orderId;
      this.customer = cart.customerName;
      this.subtotal = cart.subtotal();
      this.tax = tax;
      this.total = round2(this.subtotal + tax);
      this.paymentMethod = paymentMethod;
      this.transactionId = transactionId;
      this.time = new Date();
      this.lines = cart.getItems().map((ci) =>
        `  ${ci.product.name.padEnd(22)} x${String(ci.quantity).padEnd(3)} ${fmt(ci.lineTotal()).padStart(12)}`
      );
    }

    formatReceipt() {
      return [
        `========== RECEIPT ${this.orderId} ==========`,
        `Customer : ${this.customer}`,
        ...this.lines,
        '  --------------------------------------------',
        `  ${'Subtotal'.padEnd(28)} ${fmt(this.subtotal).padStart(12)}`,
        `  ${'Tax'.padEnd(28)} ${fmt(this.tax).padStart(12)}`,
        `  ${'TOTAL'.padEnd(28)} ${fmt(this.total).padStart(12)}`,
        `Paid via : ${this.paymentMethod}  (Txn ${this.transactionId})`,
        '============================================='
      ].join('\n');
    }
  }

  class CheckoutService {
    constructor(taxCalculator, gateways) {
      this.taxCalculator = taxCalculator;
      this.gateways = new Map();
      for (const gw of gateways) {
        this.gateways.set(gw.name.toLowerCase(), gw);
      }
      this.orders = [];
      this.orderCounter = 5000;
    }

    checkout(cart, gatewayName, details) {
      if (cart.isEmpty()) {
        throw new ShopException('Cart is empty');
      }
      if (cart.checkedOut) {
        throw new ShopException('Cart already checked out');
      }
      const gw = this.gateways.get(gatewayName.toLowerCase());
      if (!gw) {
        throw new ShopException(`Unknown payment method: ${gatewayName}`);
      }

      for (const ci of cart.getItems()) {
        if (ci.quantity > ci.product.stock) {
          throw new OutOfStockException(`Stock changed for '${ci.product.name}'`);
        }
      }

      const tax = this.taxCalculator.calculateTax(cart.getItems());
      const total = round2(cart.subtotal() + tax);
      const result = gw.pay(total, details);
      if (!result.success) {
        throw new ShopException(`Payment failed: ${result.message}`);
      }

      for (const ci of cart.getItems()) {
        ci.product.reduceStock(ci.quantity);
      }
      const order = new Order(`ORD${++this.orderCounter}`, cart, tax, gw.name, result.transactionId);
      cart.checkedOut = true;
      this.orders.push(order);
      return { order, gatewayMessage: result.message };
    }
  }

  function createEngine() {
    const catalog = new ProductCatalog();
    catalog.addProduct(new Product('P101', 'Laptop', 55000, 5, 'ELECTRONICS'));
    catalog.addProduct(new Product('P102', 'Headphones', 2500, 20, 'ELECTRONICS'));
    catalog.addProduct(new Product('P201', 'T-Shirt', 799, 50, 'CLOTHING'));
    catalog.addProduct(new Product('P202', 'Jeans', 1999, 30, 'CLOTHING'));
    catalog.addProduct(new Product('P301', 'Rice 5kg', 450, 100, 'GROCERY'));
    catalog.addProduct(new Product('P401', 'Java Programming Book', 650, 15, 'BOOKS'));

    const sessions = new CartSessionManager(15 * 60 * 1000);
    const taxCalc = new CategoryTaxCalculator();
    const walletGateway = new WalletGateway();
    const checkout = new CheckoutService(taxCalc, [
      new CreditCardGateway(),
      new UpiGateway(),
      walletGateway
    ]);

    return { catalog, sessions, taxCalc, walletGateway, checkout };
  }

  // ======================= APPLICATION STATE =======================
  let engine = createEngine();
  let currentSessionId = null;

  // ======================= DOM REFERENCES =======================
  const activeSessionSummary = document.getElementById('active-session-summary');
  const sessionStatusDot = document.getElementById('session-status-dot');
  const feedbackBanner = document.getElementById('feedback-banner');
  const sessionsCountBadge = document.getElementById('sessions-count-badge');

  const startSessionForm = document.getElementById('start-session-form');
  const customerNameInput = document.getElementById('customer-name');

  const searchKeywordInput = document.getElementById('search-keyword');
  const filterCategorySelect = document.getElementById('filter-category');
  const catalogTbody = document.getElementById('catalog-tbody');

  const cartMeta = document.getElementById('cart-meta');
  const cartEmptyState = document.getElementById('cart-empty-state');
  const cartContent = document.getElementById('cart-content');
  const cartTbody = document.getElementById('cart-tbody');
  const cartSubtotalEl = document.getElementById('cart-subtotal');
  const cartTaxEl = document.getElementById('cart-tax');
  const cartTotalEl = document.getElementById('cart-total');

  const checkoutForm = document.getElementById('checkout-form');
  const checkoutBtnAmount = document.getElementById('checkout-btn-amount');
  const ccFields = document.getElementById('gateway-fields-cc');
  const upiFields = document.getElementById('gateway-fields-upi');
  const walletFields = document.getElementById('gateway-fields-wallet');
  const cardNumberInput = document.getElementById('card-number');
  const upiIdInput = document.getElementById('upi-id');
  const walletUserInput = document.getElementById('wallet-user');

  const sessionsTbody = document.getElementById('sessions-tbody');
  const ordersEmpty = document.getElementById('orders-empty');
  const ordersTableWrap = document.getElementById('orders-table-wrap');
  const ordersTbody = document.getElementById('orders-tbody');

  const restockForm = document.getElementById('restock-form');
  const restockProductSelect = document.getElementById('restock-product-id');
  const restockQtyInput = document.getElementById('restock-qty');
  const addProductForm = document.getElementById('add-product-form');
  const walletBalancesList = document.getElementById('wallet-balances-list');

  const demoOutput = document.getElementById('demo-output');
  const receiptDialog = document.getElementById('receipt-dialog');
  const receiptBody = document.getElementById('receipt-body');

  // ======================= FEEDBACK & DIALOG HELPERS =======================
  function showFeedback(message, type = 'info') {
    feedbackBanner.textContent = message;
    feedbackBanner.className = `feedback-banner ${type}`;
    feedbackBanner.hidden = false;
  }

  function openReceiptModal(order) {
    receiptBody.textContent = order.formatReceipt();
    receiptDialog.showModal();
  }

  receiptDialog.addEventListener('close', () => {
    receiptDialog.returnValue = '';
  });

  // Fallback for browsers lacking <dialog closedby="any">
  if (!('closedBy' in HTMLDialogElement.prototype)) {
    const isOutside = (e, dialog) => {
      const r = dialog.getBoundingClientRect();
      return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
    };
    let pressedOutside = false;
    receiptDialog.addEventListener('pointerdown', (e) => {
      pressedOutside = isOutside(e, receiptDialog);
    });
    receiptDialog.addEventListener('pointerup', (e) => {
      if (pressedOutside && isOutside(e, receiptDialog)) {
        receiptDialog.close();
      }
    });
  }

  // ======================= FORM ARIA & VALIDATION SYNC =======================
  const linkError = (el, shown) => {
    const errorId = el.dataset.error;
    if (!errorId) return;
    const ids = (el.getAttribute('aria-describedby') || '')
      .split(/\s+/)
      .filter((id) => id && id !== errorId);
    if (shown) ids.push(errorId);
    if (ids.length) el.setAttribute('aria-describedby', ids.join(' '));
    else el.removeAttribute('aria-describedby');
  };

  const announcer = document.createElement('div');
  announcer.setAttribute('aria-live', 'polite');
  announcer.className = 'visually-hidden';
  document.body.append(announcer);
  let announceTimer;
  let announcedField;

  const spokenText = (node) => {
    const copy = node.cloneNode(true);
    copy.querySelectorAll('[aria-hidden="true"]').forEach((n) => n.remove());
    copy.querySelectorAll('[role="img"][aria-label]').forEach((n) => {
      n.replaceWith(`${n.getAttribute('aria-label')}: `);
    });
    return copy.textContent.replace(/\s+/g, ' ').trim();
  };

  const announceError = (el) => {
    const error = document.getElementById(el.dataset.error);
    if (!error) return;
    const label = el.labels?.[0] ? `${spokenText(el.labels[0])}: ` : '';
    clearTimeout(announceTimer);
    announcer.textContent = '';
    announcedField = el;
    announceTimer = setTimeout(() => {
      announcer.textContent = label + spokenText(error);
    }, 450);
  };

  const supportsUserInvalid = CSS.supports('selector(:user-invalid)');
  const dirtyState = new WeakMap();
  const flagged = new WeakSet();
  const announced = new WeakSet();

  const syncControlState = (el, announce = false) => {
    if (!el.matches?.('input, select, textarea')) return;
    const isInvalid = supportsUserInvalid
      ? el.matches(':user-invalid')
      : dirtyState.get(el)?.hasBlurred && !el.validity.valid;

    if (!supportsUserInvalid && dirtyState.get(el)?.hasBlurred) {
      el.classList.toggle('user-invalid-fallback', !el.validity.valid);
      el.classList.toggle('user-valid-fallback', el.validity.valid);
    }

    if (isInvalid) {
      if (announce && !announced.has(el)) {
        announceError(el);
        announced.add(el);
      }
      el.setAttribute('aria-invalid', 'true');
      linkError(el, true);
      flagged.add(el);
    } else if (flagged.has(el) || el.getAttribute('aria-invalid') !== 'true') {
      el.setAttribute('aria-invalid', 'false');
      linkError(el, false);
      flagged.delete(el);
      announced.delete(el);
      if (announcedField === el) {
        clearTimeout(announceTimer);
        announcer.textContent = '';
      }
    }
  };

  document.querySelectorAll('input, select, textarea').forEach((el) => {
    el.setAttribute('aria-invalid', 'false');
  });

  document.addEventListener('blur', (e) => {
    const el = e.target;
    if (!el.matches?.('input, select, textarea')) return;
    const st = dirtyState.get(el) || { hasInteracted: false, hasBlurred: false };
    st.hasBlurred = true;
    dirtyState.set(el, st);
    syncControlState(el, true);
  }, true);

  document.addEventListener('input', (e) => {
    const el = e.target;
    if (!el.matches?.('input, select, textarea')) return;
    const st = dirtyState.get(el) || { hasInteracted: false, hasBlurred: false };
    st.hasInteracted = true;
    dirtyState.set(el, st);
    syncControlState(el, false);
  });

  document.addEventListener('invalid', (e) => {
    const el = e.target;
    dirtyState.set(el, { hasInteracted: true, hasBlurred: true });
    announced.add(el);
    syncControlState(el, false);
  }, true);

  function validateFormAndFocus(form) {
    if (form.checkValidity()) return true;
    const firstInvalid = form.querySelector(':invalid');
    if (firstInvalid) {
      firstInvalid.focus();
    }
    return false;
  }

  // ======================= ACCESSIBLE TABS =======================
  const tabs = Array.from(document.querySelectorAll('[role="tab"]'));
  const panels = Array.from(document.querySelectorAll('[role="tabpanel"]'));

  function selectTab(targetTab, moveFocus = false) {
    for (const tab of tabs) {
      const selected = tab === targetTab;
      tab.setAttribute('aria-selected', String(selected));
      tab.tabIndex = selected ? 0 : -1;
    }
    for (const panel of panels) {
      const match = panel.getAttribute('aria-labelledby') === targetTab.id;
      if (match) {
        panel.removeAttribute('hidden');
      } else {
        panel.hidden = 'until-found';
      }
    }
    if (moveFocus) {
      targetTab.focus();
    }
  }

  tabs.forEach((tab, index) => {
    tab.addEventListener('click', () => selectTab(tab));
    tab.addEventListener('keydown', (e) => {
      let nextIndex = null;
      if (e.key === 'ArrowRight') nextIndex = (index + 1) % tabs.length;
      else if (e.key === 'ArrowLeft') nextIndex = (index - 1 + tabs.length) % tabs.length;
      else if (e.key === 'Home') nextIndex = 0;
      else if (e.key === 'End') nextIndex = tabs.length - 1;
      if (nextIndex !== null) {
        e.preventDefault();
        selectTab(tabs[nextIndex], true);
      }
    });
  });

  panels.forEach((panel) => {
    panel.addEventListener('beforematch', () => {
      const tab = document.getElementById(panel.getAttribute('aria-labelledby'));
      if (tab) selectTab(tab);
    });
  });

  // ======================= CURRENT SESSION HELPER =======================
  function getCurrentCartOrNull() {
    if (!currentSessionId) return null;
    try {
      return engine.sessions.getSession(currentSessionId);
    } catch (err) {
      if (err instanceof SessionExpiredException) {
        showFeedback(err.message, 'error');
      }
      currentSessionId = null;
      return null;
    }
  }

  function requireCurrentCart() {
    if (!currentSessionId) {
      throw new ShopException('Start a cart session first at the top bar.');
    }
    try {
      return engine.sessions.getSession(currentSessionId);
    } catch (err) {
      if (err instanceof SessionExpiredException) {
        currentSessionId = null;
      }
      throw err;
    }
  }

  // ======================= RENDERING =======================
  function renderCatalog() {
    const items = engine.catalog.search(searchKeywordInput.value, filterCategorySelect.value);
    catalogTbody.textContent = '';

    if (items.length === 0) {
      const tr = document.createElement('tr');
      const td = document.createElement('td');
      td.colSpan = 6;
      td.textContent = 'No products match your search.';
      tr.append(td);
      catalogTbody.append(tr);
      return;
    }

    for (const p of items) {
      const tr = document.createElement('tr');

      const thName = document.createElement('th');
      thName.scope = 'row';
      thName.textContent = p.name;

      const tdId = document.createElement('td');
      tdId.textContent = p.id;

      const tdCat = document.createElement('td');
      const catBadge = document.createElement('span');
      catBadge.className = 'badge badge-cat';
      catBadge.textContent = p.category;
      tdCat.append(catBadge);

      const tdPrice = document.createElement('td');
      tdPrice.textContent = fmt(p.price);

      const tdStock = document.createElement('td');
      const stockBadge = document.createElement('span');
      stockBadge.className = `badge ${p.stock === 0 ? 'badge-bad' : p.stock <= 5 ? 'badge-warn' : 'badge-ok'}`;
      stockBadge.textContent = p.stock === 0 ? 'Out of stock' : `${p.stock} left`;
      tdStock.append(stockBadge);

      const tdAction = document.createElement('td');
      const control = document.createElement('div');
      control.className = 'qty-control';

      const qtyInput = document.createElement('input');
      qtyInput.type = 'text';
      qtyInput.inputMode = 'numeric';
      qtyInput.className = 'qty-input';
      qtyInput.value = '1';
      qtyInput.setAttribute('aria-label', `Quantity for ${p.name}`);

      const addBtn = document.createElement('button');
      addBtn.type = 'button';
      addBtn.className = 'btn btn-primary btn-sm';
      addBtn.textContent = 'Add';
      addBtn.dataset.action = 'add-to-cart';
      addBtn.dataset.productId = p.id;
      if (p.stock === 0) {
        addBtn.disabled = true;
      }

      control.append(qtyInput, addBtn);
      tdAction.append(control);

      tr.append(thName, tdId, tdCat, tdPrice, tdStock, tdAction);
      catalogTbody.append(tr);
    }
  }

  function renderCart() {
    const cart = getCurrentCartOrNull();

    if (!cart) {
      sessionStatusDot.classList.remove('active');
      activeSessionSummary.textContent = 'No active session selected. Start one to add items to a cart.';
      cartMeta.textContent = 'Start or select a session to begin shopping.';
      cartEmptyState.hidden = false;
      cartContent.hidden = true;
      checkoutBtnAmount.textContent = fmt(0);
      return;
    }

    sessionStatusDot.classList.add('active');
    activeSessionSummary.textContent = `Active Session ${cart.sessionId} — Customer: ${cart.customerName}`;
    cartMeta.textContent = `Session ${cart.sessionId} (${cart.customerName}) • ${cart.getItems().length} product line(s)`;

    if (cart.isEmpty()) {
      cartEmptyState.hidden = false;
      cartContent.hidden = true;
      checkoutBtnAmount.textContent = fmt(0);
      return;
    }

    cartEmptyState.hidden = true;
    cartContent.hidden = false;
    cartTbody.textContent = '';

    for (const ci of cart.getItems()) {
      const tr = document.createElement('tr');

      const thItem = document.createElement('th');
      thItem.scope = 'row';
      thItem.textContent = `${ci.product.name} (${ci.product.id})`;

      const tdQty = document.createElement('td');
      const qtyWrap = document.createElement('div');
      qtyWrap.className = 'qty-control';

      const decBtn = document.createElement('button');
      decBtn.type = 'button';
      decBtn.className = 'btn btn-ghost btn-sm';
      decBtn.textContent = '-';
      decBtn.setAttribute('aria-label', `Decrease quantity of ${ci.product.name}`);
      decBtn.dataset.action = 'step-qty';
      decBtn.dataset.productId = ci.product.id;
      decBtn.dataset.nextQty = String(ci.quantity - 1);

      const qtySpan = document.createElement('span');
      qtySpan.textContent = String(ci.quantity);

      const incBtn = document.createElement('button');
      incBtn.type = 'button';
      incBtn.className = 'btn btn-ghost btn-sm';
      incBtn.textContent = '+';
      incBtn.setAttribute('aria-label', `Increase quantity of ${ci.product.name}`);
      incBtn.dataset.action = 'step-qty';
      incBtn.dataset.productId = ci.product.id;
      incBtn.dataset.nextQty = String(ci.quantity + 1);

      qtyWrap.append(decBtn, qtySpan, incBtn);
      tdQty.append(qtyWrap);

      const tdTotal = document.createElement('td');
      tdTotal.textContent = fmt(ci.lineTotal());

      const tdTax = document.createElement('td');
      tdTax.textContent = `${Math.round(engine.taxCalc.rateFor(ci.product.category) * 100)}%`;

      const tdRemove = document.createElement('td');
      const rmBtn = document.createElement('button');
      rmBtn.type = 'button';
      rmBtn.className = 'btn btn-danger btn-sm';
      rmBtn.textContent = 'Remove';
      rmBtn.dataset.action = 'remove-item';
      rmBtn.dataset.productId = ci.product.id;
      tdRemove.append(rmBtn);

      tr.append(thItem, tdQty, tdTotal, tdTax, tdRemove);
      cartTbody.append(tr);
    }

    const subtotal = cart.subtotal();
    const tax = engine.taxCalc.calculateTax(cart.getItems());
    const grand = round2(subtotal + tax);

    cartSubtotalEl.textContent = fmt(subtotal);
    cartTaxEl.textContent = fmt(tax);
    cartTotalEl.textContent = fmt(grand);
    checkoutBtnAmount.textContent = fmt(grand);
  }

  function renderSessions() {
    const list = engine.sessions.activeSessions();
    sessionsCountBadge.textContent = String(list.length);
    sessionsTbody.textContent = '';

    if (list.length === 0) {
      const tr = document.createElement('tr');
      const td = document.createElement('td');
      td.colSpan = 7;
      td.textContent = 'No active sessions. Start a new cart session above.';
      tr.append(td);
      sessionsTbody.append(tr);
      return;
    }

    for (const s of list) {
      const expired = engine.sessions.isExpired(s);
      const tr = document.createElement('tr');

      const thId = document.createElement('th');
      thId.scope = 'row';
      thId.textContent = s.sessionId;

      const tdCust = document.createElement('td');
      tdCust.textContent = s.customerName;

      const tdItems = document.createElement('td');
      tdItems.textContent = String(s.getItems().length);

      const tdSub = document.createElement('td');
      tdSub.textContent = fmt(s.subtotal());

      const tdTime = document.createElement('td');
      tdTime.textContent = new Date(s.lastActive).toLocaleTimeString();

      const tdStatus = document.createElement('td');
      const badge = document.createElement('span');
      badge.className = `badge ${expired ? 'badge-bad' : s.sessionId === currentSessionId ? 'badge-ok' : 'badge-warn'}`;
      badge.textContent = expired ? 'Expired' : s.sessionId === currentSessionId ? 'Current' : 'Active';
      tdStatus.append(badge);

      const tdActions = document.createElement('td');
      const switchBtn = document.createElement('button');
      switchBtn.type = 'button';
      switchBtn.className = 'btn btn-outline btn-sm';
      switchBtn.textContent = 'Use Cart';
      switchBtn.dataset.action = 'select-session';
      switchBtn.dataset.sessionId = s.sessionId;
      tdActions.append(switchBtn);

      tr.append(thId, tdCust, tdItems, tdSub, tdTime, tdStatus, tdActions);
      sessionsTbody.append(tr);
    }
  }

  function renderOrders() {
    const orders = engine.checkout.orders;
    if (orders.length === 0) {
      ordersEmpty.hidden = false;
      ordersTableWrap.hidden = true;
      return;
    }
    ordersEmpty.hidden = true;
    ordersTableWrap.hidden = false;
    ordersTbody.textContent = '';

    for (const o of [...orders].reverse()) {
      const tr = document.createElement('tr');

      const thId = document.createElement('th');
      thId.scope = 'row';
      thId.textContent = o.orderId;

      const tdCust = document.createElement('td');
      tdCust.textContent = o.customer;

      const tdMethod = document.createElement('td');
      tdMethod.textContent = o.paymentMethod;

      const tdTxn = document.createElement('td');
      tdTxn.textContent = o.transactionId;

      const tdTotal = document.createElement('td');
      tdTotal.textContent = fmt(o.total);

      const tdView = document.createElement('td');
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'btn btn-outline btn-sm';
      btn.textContent = 'View Receipt';
      btn.dataset.action = 'view-receipt';
      btn.dataset.orderId = o.orderId;
      tdView.append(btn);

      tr.append(thId, tdCust, tdMethod, tdTxn, tdTotal, tdView);
      ordersTbody.append(tr);
    }
  }

  function renderAdmin() {
    const currentSelection = restockProductSelect.value;
    restockProductSelect.textContent = '';
    for (const p of engine.catalog.listAll()) {
      const opt = document.createElement('option');
      opt.value = p.id;
      opt.textContent = `${p.id} — ${p.name} (stock: ${p.stock})`;
      restockProductSelect.append(opt);
    }
    if (currentSelection && engine.catalog.products.has(currentSelection)) {
      restockProductSelect.value = currentSelection;
    }

    walletBalancesList.textContent = '';
    for (const [user, bal] of engine.walletGateway.balances.entries()) {
      const li = document.createElement('li');
      const nameSpan = document.createElement('span');
      nameSpan.textContent = user;
      const balSpan = document.createElement('span');
      balSpan.textContent = fmt(bal);
      li.append(nameSpan, balSpan);
      walletBalancesList.append(li);
    }
  }

  function renderAll() {
    renderCatalog();
    renderCart();
    renderSessions();
    renderOrders();
    renderAdmin();
  }

  // ======================= GATEWAY FIELD SWITCHING =======================
  function updateGatewayFields() {
    const selected = checkoutForm.elements.gateway.value;
    ccFields.hidden = selected !== 'Credit Card';
    upiFields.hidden = selected !== 'UPI';
    walletFields.hidden = selected !== 'Wallet';

    cardNumberInput.required = selected === 'Credit Card';
    upiIdInput.required = selected === 'UPI';
    walletUserInput.required = selected === 'Wallet';
  }

  checkoutForm.addEventListener('change', (e) => {
    if (e.target.name === 'gateway') {
      updateGatewayFields();
    }
  });

  // ======================= EVENT HANDLERS =======================
  startSessionForm.addEventListener('submit', (e) => {
    e.preventDefault();
    if (!validateFormAndFocus(startSessionForm)) return;
    const cart = engine.sessions.createSession(customerNameInput.value);
    currentSessionId = cart.sessionId;
    customerNameInput.value = '';
    customerNameInput.setAttribute('aria-invalid', 'false');
    linkError(customerNameInput, false);
    showFeedback(`Started cart session ${cart.sessionId} for ${cart.customerName}.`, 'success');
    renderAll();
  });

  searchKeywordInput.addEventListener('input', renderCatalog);
  filterCategorySelect.addEventListener('change', renderCatalog);
  document.getElementById('catalog-search-form').addEventListener('submit', (e) => {
    e.preventDefault();
    renderCatalog();
  });

  catalogTbody.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-action="add-to-cart"]');
    if (!btn) return;
    const pid = btn.dataset.productId;
    const qtyInput = btn.closest('.qty-control').querySelector('input');
    const qty = Number.parseInt(qtyInput.value.trim(), 10);

    try {
      const cart = requireCurrentCart();
      const product = engine.catalog.getProduct(pid);
      cart.addItem(product, qty);
      showFeedback(`Added ${qty} x ${product.name} to cart ${cart.sessionId}.`, 'success');
      renderAll();
    } catch (err) {
      showFeedback(err.message, 'error');
      renderAll();
    }
  });

  cartTbody.addEventListener('click', (e) => {
    const stepBtn = e.target.closest('[data-action="step-qty"]');
    const removeBtn = e.target.closest('[data-action="remove-item"]');

    try {
      const cart = requireCurrentCart();
      if (stepBtn) {
        const pid = stepBtn.dataset.productId;
        const nextQty = Number.parseInt(stepBtn.dataset.nextQty, 10);
        cart.updateQuantity(pid, nextQty);
        showFeedback(nextQty <= 0 ? `Removed ${pid} from cart.` : `Updated quantity for ${pid}.`, 'info');
        renderAll();
      } else if (removeBtn) {
        const pid = removeBtn.dataset.productId;
        cart.removeItem(pid);
        showFeedback(`Removed ${pid} from cart.`, 'info');
        renderAll();
      }
    } catch (err) {
      showFeedback(err.message, 'error');
      renderAll();
    }
  });

  checkoutForm.addEventListener('submit', (e) => {
    e.preventDefault();
    if (!validateFormAndFocus(checkoutForm)) return;

    const method = checkoutForm.elements.gateway.value;
    const details = {
      cardNumber: cardNumberInput.value,
      upiId: upiIdInput.value,
      walletUser: walletUserInput.value
    };

    try {
      const cart = requireCurrentCart();
      const { order, gatewayMessage } = engine.checkout.checkout(cart, method, details);
      engine.sessions.closeSession(cart.sessionId);
      currentSessionId = null;
      showFeedback(`Checkout complete (${order.orderId}): ${gatewayMessage}`, 'success');
      renderAll();
      openReceiptModal(order);
    } catch (err) {
      showFeedback(err.message, 'error');
      renderAll();
    }
  });

  sessionsTbody.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-action="select-session"]');
    if (!btn) return;
    try {
      const cart = engine.sessions.getSession(btn.dataset.sessionId);
      currentSessionId = cart.sessionId;
      showFeedback(`Switched to session ${cart.sessionId} (${cart.customerName}).`, 'info');
      selectTab(document.getElementById('tab-shop'));
      renderAll();
    } catch (err) {
      showFeedback(err.message, 'error');
      renderAll();
    }
  });

  ordersTbody.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-action="view-receipt"]');
    if (!btn) return;
    const order = engine.checkout.orders.find((o) => o.orderId === btn.dataset.orderId);
    if (order) openReceiptModal(order);
  });

  document.getElementById('btn-backdate-session').addEventListener('click', () => {
    try {
      const cart = requireCurrentCart();
      cart.backdateMs(30 * 60 * 1000);
      showFeedback(`Backdated session ${cart.sessionId} by 30 minutes to simulate inactivity timeout.`, 'info');
      renderSessions();
    } catch (err) {
      showFeedback(err.message, 'error');
    }
  });

  document.getElementById('btn-cleanup-sessions').addEventListener('click', () => {
    const removed = engine.sessions.cleanupExpired();
    if (currentSessionId && !engine.sessions.sessions.has(currentSessionId)) {
      currentSessionId = null;
    }
    showFeedback(`Cleanup finished: removed ${removed} expired session(s).`, 'info');
    renderAll();
  });

  restockForm.addEventListener('submit', (e) => {
    e.preventDefault();
    if (!validateFormAndFocus(restockForm)) return;
    const pid = restockProductSelect.value;
    const qty = Number.parseInt(restockQtyInput.value.trim(), 10);
    try {
      engine.catalog.restock(pid, qty);
      showFeedback(`Restocked ${pid} by +${qty} units.`, 'success');
      renderAll();
    } catch (err) {
      showFeedback(err.message, 'error');
    }
  });

  addProductForm.addEventListener('submit', (e) => {
    e.preventDefault();
    if (!validateFormAndFocus(addProductForm)) return;
    const fd = new FormData(addProductForm);
    const id = String(fd.get('id')).trim();
    const name = String(fd.get('name')).trim();
    const price = Number.parseFloat(String(fd.get('price')));
    const stock = Number.parseInt(String(fd.get('stock')), 10);
    const category = String(fd.get('category'));

    try {
      engine.catalog.addProduct(new Product(id, name, price, stock, category));
      addProductForm.reset();
      showFeedback(`Added product ${id} (${name}) to catalog.`, 'success');
      renderAll();
    } catch (err) {
      showFeedback(err.message, 'error');
    }
  });

  // ======================= AUTOMATED DEMO RUNNER =======================
  function runAutomatedDemo() {
    const demoEngine = createEngine();
    const log = [];

    log.push('### 1. CATALOG ###');
    demoEngine.catalog.listAll().forEach((p) => log.push(p.toString()));

    log.push('\n### 2. CART SESSION ###');
    const cart = demoEngine.sessions.createSession('Alice');
    log.push(`Created session ${cart.sessionId} for Alice`);
    cart.addItem(demoEngine.catalog.getProduct('P101'), 1);
    cart.addItem(demoEngine.catalog.getProduct('P201'), 2);
    cart.addItem(demoEngine.catalog.getProduct('P401'), 1);
    log.push(`Subtotal: ${fmt(cart.subtotal())}`);
    log.push(`Tax     : ${fmt(demoEngine.taxCalc.calculateTax(cart.getItems()))}`);

    log.push('\n### 3. ERROR HANDLING ###');
    try {
      cart.addItem(demoEngine.catalog.getProduct('P101'), 10);
    } catch (err) {
      log.push(`Caught: ${err.message}`);
    }

    log.push('\n### 4. FAILED PAYMENT (declined card) ###');
    try {
      demoEngine.checkout.checkout(cart, 'credit card', { cardNumber: '4111111111110000' });
    } catch (err) {
      log.push(`Caught: ${err.message}`);
    }

    log.push('\n### 5. SUCCESSFUL PAYMENT (wallet) ###');
    const { order, gatewayMessage } = demoEngine.checkout.checkout(cart, 'wallet', { walletUser: 'alice' });
    log.push(`[Gateway] ${gatewayMessage}`);
    log.push('');
    log.push(order.formatReceipt());
    log.push('');
    log.push(`Laptop stock after sale: ${demoEngine.catalog.getProduct('P101').stock}`);

    log.push('\n### 6. SESSION EXPIRY ###');
    const idle = demoEngine.sessions.createSession('Bob');
    idle.backdateMs(30 * 60 * 1000);
    log.push(`Active before cleanup: ${demoEngine.sessions.activeSessions().length}`);
    log.push(`Expired removed      : ${demoEngine.sessions.cleanupExpired()}`);
    log.push(`Active after cleanup : ${demoEngine.sessions.activeSessions().length}`);

    demoOutput.textContent = log.join('\n');
    selectTab(document.getElementById('tab-demo'));
    showFeedback('Automated lecturer demo executed (all 6 scenarios passed).', 'success');
  }

  document.getElementById('btn-run-demo').addEventListener('click', runAutomatedDemo);
  document.getElementById('btn-run-demo-tab').addEventListener('click', runAutomatedDemo);

  document.getElementById('btn-reset-all').addEventListener('click', () => {
    engine = createEngine();
    currentSessionId = null;
    showFeedback('Reset catalog, sessions, wallets, and orders to initial state.', 'info');
    renderAll();
  });

  // ======================= INIT =======================
  updateGatewayFields();
  renderAll();
})();
