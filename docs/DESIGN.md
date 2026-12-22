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
| Customer accounts and login | Optional accounts with email and password (Cognito). Guest checkout stays: a guest tracks an order with its order ID | Login by phone needs an SMS provider and DLT registration in India; email needs neither. Keeping guest checkout avoids a step that loses customers. |
| Hosted payment gateway (UPI, cards, net banking) plus COD | COD only | A gateway needs a merchant account and KYC, which can't be created from code. The design for adding it is in section 6. |
| Tax class per product | Prices include tax | A small grocery shop sells at MRP. Add tax lines when invoicing needs them. |

## 2. Architecture

```mermaid
flowchart LR
  B["Browser<br/>(Vue app)"] -->|HTTPS| G["API Gateway<br/>HTTP API"]
  B -.->|optional| CF["CloudFront CDN"] -.-> G
  G -->|"/api/admin/*, /api/account/*<br/>token check"| C["Cognito<br/>admins and customers,<br/>two user pools"]
  G --> L["Lambda function<br/>Java 21, SnapStart"]
  L --> D[("DynamoDB<br/>one table")]
  L -->|"admin uploads"| S[("S3 bucket<br/>product pictures, private")]
  B -->|pictures| P["API Gateway REST API<br/>read-only S3 proxy"] --> S
```

- **One Lambda function** answers everything. Addresses under `/api` are the API; anything else is
  the website, whose built files are packaged inside the function's jar. The website and API
  therefore always deploy together and can't be out of step, and there is one address and no
  cross-site (CORS) configuration.
- **Two pages.** The shop is served at `/` and the admin screens at `/admin`, each with its own
  script. The shop neither links to the admin page nor loads its code. This is tidiness, not the
  protection: what protects admin data is the token check on `/api/admin/*`.
- **API Gateway (HTTP API)** provides the HTTPS address, rejects `/api/admin/*` calls that lack a
  valid admin token and `/api/account/*` calls that lack a valid customer token, and caps the
  request rate.
- **Cognito** holds accounts in two separate user pools. Anyone can create a **customer** account
  with an email address, confirmed by an emailed code. Nobody can sign up as an **admin**; admins
  are invited by email. Because the pools are separate, a token from the open-sign-up pool can
  never satisfy the admin check, by construction rather than by a rule in code.
- **DynamoDB** holds all data in one pay-per-request table.
- **S3** holds product pictures in a private bucket, read by shoppers through a second, read-only
  API Gateway address. See "Product pictures" below.
- **CloudFront** is optional (`-c cdn=true`). It needs no code change: the function already marks
  which files may be cached and for how long, and CloudFront simply obeys.

Everything is defined with CDK in `infra/`, in one stack made of six small constructs
(`Database`, `Pictures`, `CustomerAuth`, `AdminAuth`, `Backend`, `Cdn`).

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

That is the usual pattern, and CloudFront is the usual way to serve a private S3 bucket over
HTTPS. But AWS doesn't let a brand-new account create CloudFront resources until Support has
verified it, which can take days. Serving the site from the function works on day one, costs
effectively nothing at this scale (three small requests per first visit, then the browser's cache),
and leaves CloudFront as a switch to flip later rather than something the shop depends on.

### Product pictures

An admin uploads pictures for a product and puts them in order; shoppers scroll through them in
that order.

- **Where they live.** A private S3 bucket: public access is blocked, it is encrypted, and it
  accepts HTTPS only. Each picture is one file, `products/<product ID>-<random>.<type>`.
- **How shoppers get them.** Through a small API Gateway REST API whose single route,
  `GET /{file}`, reads `products/{file}` from the bucket with a role that can do only that. It
  can't list files or reach anything outside that folder, and it has its own request-rate cap.
  The alternatives were worse here: a public bucket gives up the "nothing is public" default and
  has no rate cap; serving pictures through the Lambda function would spend its ten simultaneous
  requests on a single page of thumbnails; and CloudFront, the usual answer, isn't available to a
  new account (see above). Moving to CloudFront later changes one setting, the address pictures
  are served from, and nothing in the code.
- **How they get there.** The admin page shrinks the picture in the browser (longest side 1200
  pixels, JPEG) and sends it to the API as base64 text; the function checks it and writes it to
  S3. Uploading straight to S3 with a pre-signed address would allow bigger files, but then
  nothing checks the file before it is stored. At a few hundred kilobytes a picture, the simple
  route is well inside API Gateway's and Lambda's size limits.
- **What is checked.** Size (1 MB), and that the file's first bytes are those of a JPEG, PNG or
  WebP image. The type is taken from those bytes, never from the upload's name or declared type,
  so a web page or script can't be stored and then served as if it were a picture.
- **Order.** The product record holds the list of its pictures' file names, in display order.
  Reordering rewrites that list; no file moves. At most 8 pictures a product.
- **Caching.** A file name is never reused, so pictures are served with a one-year `immutable`
  cache. A shopper's browser downloads each picture once.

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
| `PRODUCT` | product ID | SKU, name, category, unit, price, stock, visible, emoji or photo link, and the file names of its uploaded pictures in display order |
| `PIN` | PIN code | delivery fee, delivery window, active |
| `ORDER` | order ID | status, customer, lines with prices as charged, totals, payment status, courier, tracking number, timeline, complaint, and for account orders the account's ID and email |
| `IDEMP` | idempotency key | the order it produced; deleted automatically after two days |
| `AUDIT` | timestamp + suffix | who changed what |

- Money is whole **paise** everywhere, so there is no floating-point rounding.
- Order IDs (`GR-XXXXXX-XXXX-XXXX`) start with the time, so "newest orders first" is a Query in
  reverse. The last eight characters are random (about 10¹² possibilities for any given second),
  because for a guest the ID is also the key to the order.
- **My orders** uses one secondary index, `byAccount` (account ID, then order ID). Only orders
  that have an account ID appear in it, so guest orders add nothing to it.
- The pictures themselves are files in S3; the table holds only their names. The product list
  the shop loads says once where pictures are served from (`pictureBase`), and a picture's address
  is that plus its file name.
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
- **Editing a product** only succeeds if stock and pictures are still what the admin saw, so an
  order arriving or a picture added mid-edit isn't overwritten. Editing never changes pictures.
- **Adding a picture** appends its name to the product in one atomic update that is refused at 8
  pictures, so two uploads at once can't lose one or exceed the limit. The file is stored first
  and deleted again if the update is refused.
- **Reordering or removing pictures** only succeeds if the product's pictures are still the ones
  the admin was looking at. Removed files are deleted from S3 after the change is saved; if that
  delete fails, an unused file is left behind and nothing is shown wrongly.
- **Adjusting stock** adds or subtracts a difference in a single atomic update, refused if it
  would take stock below zero. It can't lose an order that arrives at the same moment, which is
  why it is the everyday way to book stock in and out.
- **Audit entries** are written in the same transaction as the change they describe.

## 5. API

All under `/api`. Bodies are JSON.

| Method and path | Who | Purpose |
| --- | --- | --- |
| `GET /products?category=&q=` | anyone | Visible products |
| `GET /serviceability/{pin}` | anyone | Do we deliver there, fee and window |
| `POST /checkout/quote` | anyone | Server-calculated lines, delivery fee and total for a cart and PIN code |
| `POST /orders` | anyone | Place a guest COD order (needs `idempotencyKey`) |
| `POST /orders/lookup` | anyone | Track an order by its order ID; personal details are masked |
| `POST /orders/{id}/issues` | guest | Report a wrong, damaged, expired, missing or undelivered item; needs the order's phone number |
| `POST /account/orders` | customer | Place a COD order that is saved to the account |
| `GET /account/orders` | customer | My orders, newest 50 |
| `GET /account/orders/{id}` | customer | One of my orders, in full |
| `POST /account/orders/{id}/issues` | customer | Report a problem with one of my orders |
| `GET /admin/products`, `POST /admin/products`, `PUT /admin/products/{id}` | admin | Catalog; set prices, details and stock |
| `POST /admin/products/{id}/stock` | admin | Adjust stock by a difference (`change`, optional `reason`) |
| `POST /admin/products/{id}/pictures` | admin | Add a picture (`data`: the file as base64 text). It goes after the existing ones |
| `PUT /admin/products/{id}/pictures` | admin | Set the pictures' order (`pictures`: file names). One left out of the list is removed |
| `GET /admin/orders?status=` | admin | Newest 200 orders |
| `PATCH /admin/orders/{id}/status` | admin | Move an order along; dispatch needs `courier` and `trackingRef` |
| `PATCH /admin/orders/{id}/issue` | admin | Resolve a complaint: refund, replacement or rejected |
| `GET /admin/pins`, `PUT /admin/pins/{pin}`, `DELETE /admin/pins/{pin}` | admin | Delivery areas |
| `GET /admin/audit` | admin | Latest 100 admin changes |

Order statuses: `PLACED → ACCEPTED → PACKED → DISPATCHED → DELIVERED`, with `CANCELLED` possible
from any status before `DELIVERED`.

Both product lists answer `{ items, pictureBase }`. Pictures are fetched from
`<pictureBase>/<file name>`, which is a separate address, not under `/api`.

## 6. Security

- HTTPS only. No card data is ever handled.
- Prices, stock and delivery fees are always read from the database; the client sends only product
  IDs and quantities.
- Admin and account routes are checked twice: by API Gateway (a valid Cognito token from the right
  user pool) and again by the function, which reads which pool issued the token. A customer token
  is refused on admin routes and the reverse.
- A signed-in customer can open only their own orders. Someone else's order looks exactly like one
  that doesn't exist.
- **Guest tracking is by order ID alone**, which is what the requirement asks for and means the
  ID works like a password for that order. Three things limit what that exposes: the ID's random
  part can't be guessed, the tracking answer masks the name and phone number and leaves out the
  address, and acting on the order (reporting a problem) additionally needs the phone number it
  was placed with. Anyone the customer forwards the ID to can see what was ordered and where it
  has got to, and nothing more.
- Customers never see staff email addresses in an order's timeline.
- Order IDs and phone numbers are sent in request bodies, never in an address, so they don't
  appear in access logs.
- **Sign-in tokens in the browser.** The website keeps only the short-lived ID token (customers:
  one day, in the browser's local storage; admins: eight hours, for the tab only) and no refresh
  token. A Content-Security-Policy header allows only the site's own scripts and connections to
  the site and Cognito, which limits what an injected script could do.
- Sign-in answers don't reveal whether an email address has an account.
- Input is validated strictly: `"5"` is not a number, `1.5` is not a quantity.
- Request rate is capped at API Gateway (50 a second, bursts of 100).
- The database has point-in-time recovery (restore to any minute of the last 35 days) and deletion
  protection, and survives deletion of the stack.
- The function's permissions are limited to reading and writing its own table and to adding and
  deleting files in the pictures folder of the pictures bucket.
- **Pictures.** Only a signed-in admin can upload, and what is stored is checked first (see
  "Product pictures" in section 2). The bucket is private; the picture address can read one named
  file from one folder and can't list them. Pictures are served with `X-Content-Type-Options:
  nosniff`, from a different address than the shop, so even a file that got past the checks could
  not run as a script in the shop's pages. S3's own error messages, which name the bucket, are
  replaced by an empty "not found". Picture file names include a random part, but treat pictures
  as public: anyone with a picture's address can load it, as with any shop.
- The role API Gateway uses to read pictures can be assumed by the API Gateway service. Its trust
  policy can't be narrowed to this account or this API, because API Gateway doesn't supply the
  condition keys (`aws:SourceAccount`, `aws:SourceArn`) for integration roles; what the role can
  do is narrow instead.
- Not turned on, and worth adding before a real launch: S3 server access logs or CloudTrail data
  events for the pictures bucket, and access logs for both API Gateway addresses.

### Adding online payments later

1. `POST /orders` with `paymentMethod: "ONLINE"` saves the order as `PAYMENT_PENDING` (taking stock,
   as now) and creates a gateway order; the browser opens the gateway's hosted checkout.
2. A new `POST /payments/webhook` verifies the gateway's signature, ignores event IDs it has seen
   before, and marks the order `PAID`.
3. A scheduled function cancels orders still `PAYMENT_PENDING` after 15 minutes, which returns
   their stock through the existing cancel path.

The gateway secret belongs in AWS Secrets Manager or SSM Parameter Store, not in code. The
interface to implement, with these steps in more detail, is the placeholder
`service/PaymentGateway.java`.

### Adding Google, Facebook or Apple sign-in later

The customer user pool can federate with all three. The providers are registered on the pool with
a hosted sign-in domain, and the website sends the customer there using the authorization-code
flow with PKCE, then swaps the returned code for the same kind of token it uses today, so nothing
downstream changes. The CDK code and the steps are in the placeholder block of
`infra/lib/constructs/customer-auth.ts`.

## 7. Requirements coverage

| ID | Requirement | Status |
| --- | --- | --- |
| FR-01 | Catalog and stock | **Done.** Up to 8 uploaded pictures a product, in an order the admin chooses. |
| FR-02 | Cart and checkout | **Done.** |
| FR-03 | Payment | **COD only.** Gateway deferred (section 6). |
| FR-04 | Orders | **Done.** |
| FR-05 | Delivery | **Done.** Manual courier booking; the admin records the tracking number at dispatch and the customer sees it. |
| FR-06 | Serviceability | **Done.** |
| FR-07 | Refund exceptions | **Done** as a report-and-decide flow. Refunds themselves are paid outside the system and the reference recorded. |
| FR-08 | Admin and audit | **Done.** Any signed-in admin can do everything; there are no finer roles yet. |

Not built, though the plan lists it for the MVP:

- **Status notifications.** Customers see status on the Track page; nothing is sent to them. SMS and
  WhatsApp in India need a provider account and DLT registration.

Customer login, which the first version left out, is now built with email and password; sign-in
with Google, Facebook or Apple is a placeholder (section 6).

Other known gaps: admin MFA can be enabled in Cognito but there is no enrolment screen; the admin
order list shows the newest 200; a guest order can't yet be added to an account afterwards;
verification emails use Cognito's built-in sender, which is limited to about 50 a day; alarms exist but don't notify anyone until an email is subscribed;
no custom domain.

## 8. Cost

Everything is pay-per-use and nothing runs while the shop is idle. For a small shop (hundreds to a
few thousand orders a month) Lambda, API Gateway, DynamoDB and Cognito usage is small enough to sit
inside or close to AWS's free allowances; expect the monthly bill to be a small fraction of the
₹4,000 the original plan set aside for hosting. Check current AWS pricing before relying on a figure.
The things that would add cost are a custom domain, SMS, and CloudFront at high traffic.

Product pictures add S3 storage and, each time a browser first loads a picture, one request to the
picture address and the download itself. Pictures are a few hundred kilobytes each and browsers
keep them for a year, so this grows with new visitors rather than with page views. The picture
address is a REST API, which is priced differently from the HTTP API in front of the shop. Current
prices: [S3](https://aws.amazon.com/s3/pricing/) and
[API Gateway](https://aws.amazon.com/api-gateway/pricing/).
