# Design

This document reviews the original plan (*Grocery Commerce Platform: requirements, HLD and LLD*)
and records what was built instead, and why. The goals for the review were performance, low cost
and simplicity, with a first version small enough to run and operate by one person.

## 1. What changed from the original plan

| Original plan | What was built | Why |
| --- | --- | --- |
| WooCommerce site on paid hosting, plus a Flutter template for Android and iOS | One responsive web app (Vue) that works on phones and desktops | The plan itself says three platforms don't fit the budget and to start with the website. One codebase, no app-store accounts or reviews. |
| Always-on hosting (WordPress, PHP, MySQL) | Serverless: AWS Lambda, API Gateway, DynamoDB | Nothing runs when nobody is shopping, so an idle shop costs nothing. No servers, plugins or databases to patch. |
| Separate `Product` and `Inventory` records, with stock reserved at checkout and released on expiry | Stock is a field on the product, taken at the moment the order is saved | With cash on delivery there is no "waiting for payment" window, so there is nothing to reserve or expire. Taking stock and saving the order happen in one all-or-nothing write. |
| `Shipment` and `SupportCase` as their own records | Courier, tracking reference and the customer's complaint are fields on the order | In phase 1 a courier is booked by hand, one per order, and an order has at most one complaint. Separate records would add joins without adding information. |
| Customer accounts and login | Guest checkout. A customer tracks an order with its order ID and the phone number used | Login by phone needs an SMS provider and DLT registration in India. Guest checkout removes that cost and a step that loses customers. **This drops a P0 item from the plan; see section 7.** |
| Hosted payment gateway (UPI, cards, net banking) plus COD | COD only | A gateway needs a merchant account and KYC, which can't be created from code. The design for adding it is in section 6. |
| Tax class per product | Prices include tax | A small grocery shop sells at MRP. Add tax lines when invoicing needs them. |

## 2. Architecture

```mermaid
flowchart LR
  B["Browser<br/>(Vue app)"] -->|HTTPS| G["API Gateway<br/>HTTP API"]
  B -.->|optional| CF["CloudFront CDN"] -.-> G
  G -->|"/api/admin/*<br/>token check"| C["Cognito<br/>admin sign-in"]
  G --> L["Lambda function<br/>Java 21, SnapStart"]
  L --> D[("DynamoDB<br/>one table")]
```

- **One Lambda function** answers everything. Addresses under `/api` are the API; anything else is
  the website, whose built files are packaged inside the function's jar. The website and API
  therefore always deploy together and can't be out of step, and there is one address and no
  cross-site (CORS) configuration.
- **API Gateway (HTTP API)** provides the HTTPS address, rejects `/api/admin/*` calls that lack a
  valid admin token, and caps the request rate.
- **Cognito** holds admin accounts. Nobody can sign up; admins are invited by email.
- **DynamoDB** holds all data in one pay-per-request table.
- **CloudFront** is optional (`-c cdn=true`). It needs no code change: the function already marks
  which files may be cached and for how long, and CloudFront simply obeys.

Everything is defined with CDK in `infra/`, in one stack made of four small constructs
(`Database`, `AdminAuth`, `Backend`, `Cdn`).

### Delivery pipeline

One GitHub Actions workflow builds and tests every push and pull request. A push to `main` that
passes is deployed with `cdk deploy`, using the package that was just tested, and the live shop is
then checked with the read-only smoke test.

GitHub holds no AWS keys. Each run proves which repository and branch it belongs to with a signed,
short-lived token (OIDC), and AWS exchanges it for one-hour credentials for a role that only that
repository's `main` branch may use. The role can do one thing: use the two roles `cdk bootstrap`
created for deploying. It lives in its own small stack (`GroceryStoreDeployAccess`), created once
from a developer's machine, so a deployment from GitHub never changes the rule about who may
deploy. Deployments run one at a time.

### Why not S3 + CloudFront for the website?

That is the usual pattern, and CloudFront would be the only way to serve a private S3 bucket over
HTTPS. But AWS doesn't let a brand-new account create CloudFront resources until Support has
verified it, which can take days. Serving the site from the function works on day one, costs
effectively nothing at this scale (three small requests per first visit, then the browser's cache),
and leaves CloudFront as a switch to flip later rather than something the shop depends on.

## 3. Performance

- **SnapStart** saves the function after start-up and resumes from that snapshot, removing most of
  Java's cold-start delay. It is free for Java. The function does a throwaway database read and
  loads the home page during start-up so that work is in the snapshot too.
- **Small jar, light HTTP client.** Plain Java with the AWS SDK's `url-connection-client`; no web
  framework, Netty or Apache client.
- **ARM (Graviton) with 1 GB of memory.** Lambda gives CPU in proportion to memory, and ARM is
  cheaper per millisecond.
- **Website files** are gzip-compressed once and kept in memory. Files with a fingerprint in their
  name are served with a one-year `immutable` cache; the page itself is always re-checked, so a new
  release shows up immediately.
- **The catalog is one DynamoDB Query.** The storefront loads it once and searches and filters in
  the browser.

## 4. Data model

One table. The partition key `pk` is the kind of record and the sort key `sk` is its ID.

| `pk` | `sk` | Holds |
| --- | --- | --- |
| `PRODUCT` | product ID | SKU, name, category, unit, price, stock, visible, emoji or photo link |
| `PIN` | PIN code | delivery fee, delivery window, active |
| `ORDER` | order ID | status, customer, lines with prices as charged, totals, payment status, courier, tracking reference, timeline, complaint |
| `IDEMP` | idempotency key | the order it produced; deleted automatically after two days |
| `AUDIT` | timestamp + suffix | who changed what |

- Money is whole **paise** everywhere, so there is no floating-point rounding.
- Order IDs (`GR-XXXXXX-XXXX`) start with the time, so "newest orders first" is a Query in reverse.
- Putting every record of a kind under one partition key is right for a single shop. If order
  volume ever approaches DynamoDB's per-partition limits (thousands of writes a second), split the
  `ORDER` key by day; nothing else changes.

### Consistency rules

- **Placing an order** is one transaction: take stock for each line (only if the product is visible
  and enough is left), save the order, and save the idempotency key. If any part fails, none of it
  happens. Two customers can't both buy the last item.
- **Idempotency.** The browser sends one key per version of the cart. A double tap or a retry on a
  bad connection returns the first order instead of creating a second.
- **Status changes** only succeed if the order is still in the status the admin saw, so two admins
  can't both act on it. Cancelling before dispatch returns stock in the same transaction.
- **Editing a product** only succeeds if stock is still what the admin saw, so an order arriving
  mid-edit isn't overwritten.
- **Audit entries** are written in the same transaction as the change they describe.

## 5. API

All under `/api`. Bodies are JSON.

| Method and path | Who | Purpose |
| --- | --- | --- |
| `GET /products?category=&q=` | anyone | Visible products |
| `GET /serviceability/{pin}` | anyone | Do we deliver there, fee and window |
| `POST /checkout/quote` | anyone | Server-calculated lines, delivery fee and total for a cart and PIN code |
| `POST /orders` | anyone | Place a COD order (needs `idempotencyKey`) |
| `POST /orders/lookup` | anyone | Track an order by order ID and phone number |
| `POST /orders/{id}/issues` | customer | Report a wrong, damaged, expired, missing or undelivered item |
| `GET /admin/products`, `POST /admin/products`, `PUT /admin/products/{id}` | admin | Catalog and stock |
| `GET /admin/orders?status=` | admin | Newest 200 orders |
| `PATCH /admin/orders/{id}/status` | admin | Move an order along; dispatch needs `courier` and `trackingRef` |
| `PATCH /admin/orders/{id}/issue` | admin | Resolve a complaint: refund, replacement or rejected |
| `GET /admin/pins`, `PUT /admin/pins/{pin}`, `DELETE /admin/pins/{pin}` | admin | Delivery areas |
| `GET /admin/audit` | admin | Latest 100 admin changes |

Order statuses: `PLACED → ACCEPTED → PACKED → DISPATCHED → DELIVERED`, with `CANCELLED` possible
from any status before `DELIVERED`.

## 6. Security

- HTTPS only. No card data is ever handled.
- Prices, stock and delivery fees are always read from the database; the client sends only product
  IDs and quantities.
- Admin routes are checked twice: by API Gateway (valid Cognito token) and again by the function.
- Customers never see staff email addresses in an order's timeline.
- A customer's phone number is sent in request bodies, never in an address, so it doesn't appear
  in access logs.
- Input is validated strictly: `"5"` is not a number, `1.5` is not a quantity.
- Request rate is capped at API Gateway (50 a second, bursts of 100).
- The database has point-in-time recovery (restore to any minute of the last 35 days) and deletion
  protection, and survives deletion of the stack.
- The function's permissions are limited to reading and writing its own table.

### Adding online payments later

1. `POST /orders` with `paymentMethod: "ONLINE"` saves the order as `PAYMENT_PENDING` (taking stock,
   as now) and creates a gateway order; the browser opens the gateway's hosted checkout.
2. A new `POST /payments/webhook` verifies the gateway's signature, ignores event IDs it has seen
   before, and marks the order `PAID`.
3. A scheduled function cancels orders still `PAYMENT_PENDING` after 15 minutes, which returns
   their stock through the existing cancel path.

The gateway secret belongs in AWS Secrets Manager or SSM Parameter Store, not in code.

## 7. Requirements coverage

| ID | Requirement | Status |
| --- | --- | --- |
| FR-01 | Catalog and stock | **Done.** Photo is a link, not an upload. |
| FR-02 | Cart and checkout | **Done.** |
| FR-03 | Payment | **COD only.** Gateway deferred (section 6). |
| FR-04 | Orders | **Done.** |
| FR-05 | Delivery | **Done.** Manual courier booking with reference. |
| FR-06 | Serviceability | **Done.** |
| FR-07 | Refund exceptions | **Done** as a report-and-decide flow. Refunds themselves are paid outside the system and the reference recorded. |
| FR-08 | Admin and audit | **Done.** Any signed-in admin can do everything; there are no finer roles yet. |

Not built, though the plan lists them for the MVP:

- **Customer login.** Replaced by guest checkout (section 1).
- **Status notifications.** Customers see status on the Track page; nothing is sent to them. SMS and
  WhatsApp in India need a provider account and DLT registration.

Other known gaps: admin MFA can be enabled in Cognito but there is no enrolment screen; the admin
order list shows the newest 200; alarms exist but don't notify anyone until an email is subscribed;
no custom domain.

## 8. Cost

Everything is pay-per-use and nothing runs while the shop is idle. For a small shop (hundreds to a
few thousand orders a month) Lambda, API Gateway, DynamoDB and Cognito usage is small enough to sit
inside or close to AWS's free allowances; expect the monthly bill to be a small fraction of the
₹4,000 the original plan set aside for hosting. Check current AWS pricing before relying on a figure.
The things that would add cost are a custom domain, SMS, and CloudFront at high traffic.
