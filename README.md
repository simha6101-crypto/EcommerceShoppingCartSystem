# E-Commerce Shopping Cart System

A console-based Java E-Commerce Shopping Cart System featuring:

- **Product catalog management** (`Product`, `ProductCatalog`)
- **Active cart session tracking with expiry** (`ShoppingCart`, `CartItem`, `CartSessionManager`)
- **Category-based tax calculation** (`TaxCalculator`, `CategoryTaxCalculator`)
- **Simulated payment gateways** (`CreditCardGateway`, `UpiGateway`, `WalletGateway`)
- **Checkout orchestration & receipt generation** (`CheckoutService`, `Order`)

## Requirements

- **Java 11 or higher** (uses only standard JDK libraries; no external dependencies or build tools required)

## How to Run

Interactive menu mode:
```bash
java ECommerceSystem.java
```

Automatic demo mode:
```bash
java ECommerceSystem.java demo
```
