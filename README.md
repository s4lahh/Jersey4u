# Jersey4U — The Football Vault

Full-stack football jersey e-commerce platform and live 2D kit customizer built with **Java 17**, **Spring Boot 3**, **Spring Security 6 (JWT)**, **React 19 (Vite)**, **MySQL / TiDB Cloud**, **Razorpay**, and **Docker**.

---

## Live Deployments

- **Storefront (Vercel):** https://jersey4u.vercel.app
- **Backend REST API (Render Docker):** https://jersey4u-backend.onrender.com
- **Interactive API Docs (Swagger UI):** https://jersey4u-backend.onrender.com/swagger-ui.html

*(Note: Backend runs on Render's free tier, which sleeps after 15 minutes of inactivity; the storefront renders cached/starter catalog data with skeleton loaders while waking the backend in the background.)*

---

## Architecture Overview

```
React 19 + Vite SPA (Vercel)
   ├── Catalog Cache + Skeleton UI + Custom Fetch Client (timeout & cold-start retry)
   └── REST + Bearer JWT (HTTPS)
          │
          ▼
Spring Boot 3.2.5 API (Render — Docker multi-stage JRE 17 Alpine)
   ├── Spring Security 6 + JJWT 0.12.6 (Stateless RBAC: ROLE_CUSTOMER / ROLE_ADMIN)
   ├── OrderService (Server-side INR/paise pricing, Razorpay Orders API, HMAC-SHA256 verification, refunds)
   ├── AuthService (BCrypt password hashing, 6-digit SecureRandom OTP signup & password reset)
   ├── EmailService (@Async transactional HTML emails via Brevo/Resend HTTPS API + JavaMailSender SMTP fallback)
   └── SpringDoc OpenAPI 3 / Swagger UI
          │
          ├──► TiDB Cloud Serverless MySQL (HikariCP SSL connection pool)
          ├──► Razorpay Payment Gateway (Orders, Checkout verification & Refunds API)
          └──► Brevo Transactional Email API (Port 443 HTTPS)
```

---

## Key Features

### Customer Storefront & Customizer
- **Responsive Storefront:** Optimized layouts across mobile (`375px`, 2-column grid), tablet, laptop, and desktop with zero navbar clipping.
- **2D Interactive Kit Customizer:** Real-time preview for player name, squad number, font finish (Official / Gold Foil), and sleeve patches (League / UCL) with live INR pricing.
- **Resilient Catalog Loading:** `localStorage` stale-while-revalidate caching + animated shimmer skeletons + starter catalog fallback during cloud cold starts.

### Authentication & Email Verification
- **Email OTP Registration:** 2-step signup sends a 6-digit `SecureRandom` OTP (10-minute expiry, 5-attempt lockout) before activating accounts.
- **Forgot Password Reset:** 2-step email OTP verification (`POST /api/auth/forgot-password/send-otp` and `/reset`) with purpose isolation and BCrypt re-hashing.
- **Stateless JWT RBAC:** Separate `ROLE_CUSTOMER` and `ROLE_ADMIN` authorizations enforced by `JwtAuthenticationFilter` and `SecurityConfig`.

### Checkout, Payments, Cancellations & Refunds
- **Zero Trust Pricing:** Backend recalculates item prices, customization fees, and Pan-India shipping thresholds (`FREE >= ₹999`, else `₹99`) directly from the database in paise.
- **Razorpay + COD + Recovery:** Full Razorpay Orders API integration with HMAC-SHA256 signature verification, Cash on Delivery support, and 1-click pending-order conversion to COD if a browser shield or payment popup fails.
- **Order Tracking & Lifecycle:** Customers can cancel unpaid/pre-shipping orders (`AWAITING_PAYMENT`, `CONFIRMED`, `PROCESSING`), trigger automated Razorpay refunds when paid online, and click **"I Have Received This Order"** upon delivery.
- **Automated HTML Emails:** Non-blocking `@Async` emails for OTPs, order confirmations (both Razorpay & COD), every Admin status update (`CONFIRMED`, `PROCESSING`, `SHIPPED`, `OUT_FOR_DELIVERY`, `DELIVERED`, `CANCELLED`), and cancellation refunds.

### Admin Dashboard
- **Inventory Control:** Add new kits, toggle stock status live (`In Stock` / `Sold Out`), or remove kits.
- **Order Management:** Orders sorted newest-first, classified into live status filter tabs with counts, displaying customer delivery confirmation timestamps and refund statuses.

---

## Tech Stack

- **Backend:** Java 17, Spring Boot 3.2.5 (Web, Data JPA, Security, Mail), JJWT 0.12.6, Razorpay Java SDK 1.4.10, SpringDoc OpenAPI 2.5.0
- **Frontend:** React 19, Vite 8, CSS3, Razorpay Standard Checkout SDK
- **Database:** MySQL 8.0 (local Docker) / TiDB Cloud Serverless MySQL (production)
- **Testing:** JUnit 5, Mockito, Spring Security Test, MockMvc (`23` unit & controller tests)
- **DevOps & Hosting:** Docker (multi-stage Maven/Temurin & Node/Nginx builds), Docker Compose, Vercel, Render

---

## Quick Demo Guide

- **Admin Account (seeded via `DataInitializer`):**
  - Email: `admin@jersey4u.in`
  - Password: `admin123`
- **Customer Account:** Click **Sign In → Create Account**, verify via the 6-digit email OTP, or use **Forgot password?** to reset via OTP.
- **Razorpay Test Card (in Test Mode):** Card `4111 1111 1111 1111`, any future expiry (`12/28`), any 3-digit CVV (`123`). *(Disable ad-blockers/privacy shields if the third-party Razorpay popup is blocked, or use Cash on Delivery.)*

---

## Project Structure

```text
jersey4u/
├── backend/                  # Spring Boot 3 REST API, security, services & JUnit/MockMvc tests
│   ├── Dockerfile            # Multi-stage Maven build -> Eclipse Temurin 17 JRE Alpine
│   └── pom.xml
├── frontend/                 # React 19 + Vite SPA
│   ├── Dockerfile            # Multi-stage Node build -> Nginx static SPA server
│   ├── nginx.conf
│   └── src/
├── docker-compose.yml        # Full-stack local orchestration (MySQL 8 + Backend + Nginx Frontend)
└── .env.example              # Environment variable template
```

---

## Running Locally

### Option 1: Docker Compose (Recommended)
```bash
cp .env.example .env
# Fill in optional Razorpay / Brevo / SMTP keys in .env
docker compose up --build
```
- Storefront: `http://localhost:3000`
- Backend API: `http://localhost:8081`
- Swagger UI: `http://localhost:8081/swagger-ui.html`

### Option 2: Run Backend & Frontend Separately
**Backend (requires Java 17, Maven, and MySQL running on port `3306`):**
```bash
cd backend
mvn spring-boot:run
```

**Frontend (requires Node.js 18+):**
```bash
cd frontend
npm install
npm run dev
```
- Frontend dev server: `http://localhost:5173` (defaults `VITE_API_BASE_URL` to `http://localhost:8081`).

---

## Running Tests & Production Build

**Backend Unit & Controller Tests (23 tests):**
```bash
cd backend
mvn test
```

**Frontend Production Build & Linter:**
```bash
cd frontend
npm run lint
npm run build
```
