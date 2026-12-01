# E-Commerce Shopping Cart System

A Java E-Commerce Shopping Cart System with an interactive web dashboard, console menu, and automatic demo mode, featuring:

- **Live GitHub Pages Demo:** https://simha6101-crypto.github.io/EcommerceShoppingCartSystem/ ([index.html](index.html), [styles.css](styles.css), [app.js](app.js))
- **Product catalog management** (`Product`, `ProductCatalog`)
- **Active cart session tracking with 15-minute expiry** (`ShoppingCart`, `CartItem`, `CartSessionManager`)
- **Category-based GST tax calculation** (`TaxCalculator`, `CategoryTaxCalculator`)
- **Simulated payment gateways** (`CreditCardGateway`, `UpiGateway`, `WalletGateway`)
- **Checkout orchestration & receipt generation** (`CheckoutService`, `Order`)
- **Interactive web dashboard** (`HttpServer` REST API + [web/index.html](web/index.html))

## Requirements

- **Java 11 or higher** (uses only standard JDK libraries; no external dependencies or build tools required)

## How to Run

### 1. Interactive Web Dashboard
```bash
java ECommerceSystem.java web
```
Then open `http://localhost:8080` in your browser (or pass a custom port: `java ECommerceSystem.java web 9090`, or set `PORT`).

### 2. Interactive Console Menu
```bash
java ECommerceSystem.java
```

### 3. Automatic Demo
```bash
java ECommerceSystem.java demo
```

## Deploy with Docker

A [Dockerfile](Dockerfile) is included for platforms like Render, Railway, Fly.io, or Google Cloud Run:
```bash
docker build -t ecommerce-dashboard .
docker run -p 8080:8080 ecommerce-dashboard
```
