# Fresh Basket: a small grocery shop on AWS

A working online grocery shop: customers browse, check delivery to their PIN code and order with
cash on delivery, as a guest or with an account; the shop owner manages products, stock, delivery
areas, product pictures and orders from a separate admin page.

- **Frontend:** Vue 3 (Vite), one responsive web app for phones and desktops
- **Backend:** Java 21 on AWS Lambda, no framework
- **Data:** one DynamoDB table; product pictures in a private S3 bucket
- **Sign-in:** Amazon Cognito, with customers and admins in two separate user pools
- **Infrastructure:** AWS CDK (TypeScript)

Nothing runs while the shop is idle, so it costs close to nothing at small scale.
The reasoning behind the design, and how it differs from the original plan, is in
[docs/DESIGN.md](docs/DESIGN.md).

## How it fits together

```mermaid
flowchart LR
  B["Browser<br/>(Vue app)"] -->|HTTPS| G["API Gateway"]
  B -.->|optional| CF["CloudFront CDN"] -.-> G
  G -->|"/api/admin/*<br/>/api/account/*"| C["Cognito<br/>checks the sign-in token"]
  G --> L["Lambda function<br/>Java 21"]
  L --> D[("DynamoDB")]
  L -->|"admin uploads"| S[("S3 bucket<br/>product pictures, private")]
  B -->|pictures| P["Picture address<br/>API Gateway, read-only"] --> S
```

One Lambda function serves both the website and the API (`/api/*`), so there is a single address
and a single thing to deploy. The website is two pages: the shop at `/` and the admin screens at
`/admin`. The shop does not link to the admin page or load its code.

Product pictures are the one thing the function doesn't serve. They sit in a private S3 bucket and
shoppers' browsers load them from a second, read-only address that can do nothing but hand out a
picture by its file name.

## What's in the repository

```
backend/    Java API and website host (Maven)
  src/main/java/com/grocery/
    Handler.java      Lambda entry point
    ApiRoutes.java    every API address in one place
    domain/           records (Product, Order, ...), order statuses, input validation,
                      checks on uploaded pictures
    service/          catalog, checkout, orders, delivery areas, audit log,
                      PaymentGateway (placeholder)
    store/            DynamoDB access, picture storage (S3)
    http/             router, request parsing, who is signed in, static website
    error/            ApiException
  src/test/           unit tests
frontend/   Vue storefront and admin screens (Vite), built as two pages
  index.html, src/main.js, src/App.vue             the shop, served at /
  admin/index.html, src/admin.js, src/AdminApp.vue the admin page, served at /admin
  src/views/          Shop, Cart, Track order, Account (sign-in and My orders), Admin
  src/components/     product picture gallery, order details, account forms, quantity
                      stepper, admin tabs (including the picture manager)
  src/services/       API client, customer sign-in, admin sign-in
  src/stores/         cart, catalog
  src/utils/          money and date formats, shrinking a picture before upload
  tests/              component tests
infra/      AWS CDK app
  lib/grocery-stack.ts        the shop's stack
  lib/deploy-access-stack.ts  optional: the role GitHub Actions deploys with
  lib/constructs/             database, pictures, customer sign-in, admin sign-in, backend,
                              optional CDN
  lib/seed-data.ts            sample products and PIN codes
scripts/    build, deploy, turn on continuous deployment, invite an admin, end-to-end test
.github/    the CI/CD workflow
docs/       design notes
```

## Deploy it

You need Node.js 20+, Java 21+, Maven, and the AWS CLI signed in to your account
(`aws login --profile <name>`).

Once per AWS account and Region, prepare it for CDK:

```bash
cd infra && npm ci && npx cdk bootstrap --profile <name>
```

Then build and deploy:

```bash
scripts/deploy.sh --profile <name>
```

The shop's address is printed at the end (`SiteUrl`). The first deployment loads 16 sample
products and three sample Bengaluru PIN codes; replace them from the admin screen.

### Invite the first admin

```bash
scripts/create-admin.sh you@example.com --profile <name>
```

Cognito emails a temporary password. Sign in at `<shop address>/admin` and choose your own.
Admins can only be invited this way: the admin page has no sign-up, and a customer account never
works there.

### Check a deployment

```bash
scripts/smoke_test.py --profile <name>          # read-only, safe on a live shop
scripts/smoke_test.py --profile <name> --full   # also runs test orders through the whole workflow
```

`--full` creates a temporary admin, two temporary customers, a product with two pictures, a
delivery area, a guest order and an account order, and deletes all of them when it finishes. The
temporary sign-ins are created without sending any email.

### Deploy automatically from GitHub (optional)

```bash
scripts/setup-cd.sh --profile <name>
```

Run this once, from a clone of your GitHub repository, with the GitHub CLI (`gh`) signed in. From
then on, every push to `main` that passes its tests is deployed by GitHub Actions and the live
shop is checked afterwards. The **Run workflow** button on the repository's Actions tab redeploys
`main` by hand. Pull requests and other branches are built and tested but never deployed.

How it works, and what it means for security:

- **No AWS keys are stored in GitHub.** For each run, GitHub signs a short-lived token saying which
  repository and branch the run belongs to; AWS checks it and hands back credentials that last an
  hour. The script creates the IAM role involved (`GroceryStoreGitHubDeploy`) and saves its ARN and
  the Region as repository variables, which is what switches the deploy job on.
- **Only this repository's `main` branch can use the role.** A fork, another branch or a pull
  request is refused by AWS.
- **Whoever can push to `main` can change what runs in your AWS account**, because deploying means
  running CloudFormation with the broad permissions `cdk bootstrap` set up. Keep write access to
  the repository to people you would give the AWS account to.

To turn it off, delete the variable and the role:

```bash
gh variable delete AWS_DEPLOY_ROLE_ARN
```

```bash
aws cloudformation delete-stack --stack-name GroceryStoreDeployAccess --profile <name>
```

### Add the CloudFront CDN (optional)

```bash
scripts/deploy.sh --profile <name> -c cdn=true
```

If GitHub deploys for you, set `"cdn": true` in `infra/cdk.json` and push instead; otherwise the
next automatic deployment would remove the CDN again.

A new AWS account can't create CloudFront resources until AWS Support has verified it. If the
deployment fails with *"Your account must be verified before you can add new CloudFront resources"*,
open a case in the AWS Support Center (Account and billing), quote that message, and deploy again
once they confirm. The shop works without it; the CDN only makes the site's files load faster from
locations near your customers. The shop's address changes to the CloudFront one when you turn it on.

## Work on it locally

```bash
cd backend && mvn test                 # backend unit tests
cd frontend && npm ci && npm test      # frontend component tests

# Run the Vue app locally against a deployed backend:
cd frontend && SITE_URL=<shop address> npm run dev
```

GitHub Actions builds and tests both and synthesizes the CDK app on every push and pull request
(see [.github/workflows/ci.yml](.github/workflows/ci.yml)).

## What the shop does

**Customers**

- Browse and search the catalog; sold-out items can't be added.
- **Look through each product's pictures.** Swipe on a phone, or use the arrows or arrow keys, to
  move through them in the order the shop chose. Tapping a picture opens them larger.
- See the delivery fee and delivery window for their PIN code before ordering; unserved PIN codes can't order.
- Pay cash on delivery.
- **Order with an account.** Create one with an email address and password (a code is emailed to
  confirm the address), sign in, and every order placed while signed in is listed under
  **My orders**, with its progress, courier and tracking number.
- **Or order as a guest.** No sign-in. The order ID shown when the order is placed is the only way
  to find it again, on the **Track order** page. Because the ID is all it takes, that page shows
  the order's progress and items but masks personal details: first name, last four digits of the
  phone number, PIN code, and no address.
- Report an item that was wrong, damaged, expired, missing or not delivered. A guest confirms the
  phone number the order was placed with; a signed-in customer doesn't need to.

**Admins** (at `/admin`, invited by email)

- Move orders through Placed → Accepted → Packed → Dispatched → Delivered, or cancel them.
  Dispatching asks for the courier and the tracking number, which the customer then sees.
  Cancelling before dispatch puts stock back.
- **Keep inventory.** Add stock when a delivery arrives or take it off for damage with
  **Adjust stock**, which changes the count by a difference and so is safe while orders are coming
  in. Editing a product sets prices, details and an absolute stock figure. Stock goes down
  automatically with each order, and sold-out items can't be ordered.
- Add and hide products.
- **Upload product pictures and choose their order.** Open a product with **Edit**, then
  **Add pictures** (several at once is fine). **← Earlier** and **Later →** set the order
  shoppers see, and the first picture is the one shown in the shop's grid; **Remove** takes one
  away. Each change is saved straight away. A product can have up to 8 pictures. A product
  without any shows its photo link or emoji, as before.
- Manage delivery PIN codes, fees and delivery windows.
- Resolve reported problems as refund, replacement or rejected.
- See which orders came from an account and which from a guest.
- See a log of every admin change, including each stock adjustment and its reason.

## To-dos

Each of these has a placeholder in the code marked `TODO(...)`, with the steps written next to it.

- [ ] **Sign-in with Google, Facebook or Apple.** `TODO(sso)`. Not built; the sign-in form says
  "coming soon". Steps: create an OAuth app with each provider, add them to the customer user pool
  as identity providers with a hosted sign-in domain, then finish `signInWithProvider()` in the
  website using the authorization-code flow with PKCE. Full instructions and the CDK code to
  uncomment are in [customer-auth.ts](infra/lib/constructs/customer-auth.ts); the website side is
  in [customerAuth.js](frontend/src/services/customerAuth.js) and
  [AccountForms.vue](frontend/src/components/AccountForms.vue).
- [ ] **Payment gateway and UPI.** `TODO(payments)`. Not built; the cart shows "UPI or card (coming
  soon)" disabled, and the API accepts cash on delivery only. This needs a merchant account with a
  gateway (Razorpay, Cashfree, PhonePe, ...) first. The interface to implement and the seven steps
  (pending-payment orders, webhook, expiry, refunds) are in
  [PaymentGateway.java](backend/src/main/java/com/grocery/service/PaymentGateway.java); the places
  to change are marked in `CheckoutService.java`, `ApiRoutes.java` and `CartView.vue`.
- [x] **Admin records the delivery tracking number when an order ships.** Already works: an order
  can't be marked dispatched without a courier and tracking number, both are stored on the order,
  and the customer sees them. Still to do, `TODO(courier)` in
  [OrderService.java](backend/src/main/java/com/grocery/service/OrderService.java):
  - [ ] let an admin correct the tracking number after dispatch;
  - [ ] turn the number into a link to the courier's tracking page;
  - [ ] book the courier through its API so the number is filled in automatically.
- [x] **Customers track orders under the Orders tab of their account, or by order ID for guest
  orders.** Both work, as described above. Still to do:
  - [ ] let a signed-in customer add an earlier guest order to their account;
  - [ ] save delivery addresses to the account (today they are remembered in the browser).

Also not built: SMS or WhatsApp notifications, and a screen for admins to set up an authenticator
app. See [docs/DESIGN.md](docs/DESIGN.md).

## Operating notes

- **Data safety.** The orders table can be restored to any minute of the last 35 days
  (point-in-time recovery), has deletion protection, and is kept if the stack is deleted.
- **Alarms.** Two CloudWatch alarms watch for failing requests. They notify nobody until you add
  an action (for example an SNS email subscription) in the CloudWatch console.
- **Request limit.** API Gateway allows 50 requests a second (bursts of 100).
- **Simultaneous requests.** A new AWS account lets Lambda handle 10 requests at the same moment.
  That is plenty for a small shop. AWS raises the limit as usage grows, and you can ask for more in
  the Service Quotas console (Lambda, "Concurrent executions").
- **Pictures.** The admin page shrinks each picture to at most 1200 pixels on its long side and
  converts it to JPEG before uploading, so a phone photo of several megabytes arrives as a few
  hundred kilobytes. The server accepts JPEG, PNG and WebP up to 1 MB, decides the type from the
  file's contents, and refuses anything else. Every picture gets a new file name that is never
  reused, so browsers keep it for a year; replacing a picture means uploading the new one and
  removing the old. The picture address allows 100 requests a second (bursts of 200).
- **Picture storage is kept** if the stack is deleted, like the orders table, and a removed
  picture's file is deleted from it. Storage and downloads are billed by use: see
  [S3 pricing](https://aws.amazon.com/s3/pricing/) and
  [API Gateway pricing](https://aws.amazon.com/api-gateway/pricing/) (the picture address is a
  REST API).
- **Money** is stored in paise. The admin screen takes and shows rupees.
- **Customer sign-in lasts a day.** The browser keeps only a one-day sign-in token, so a customer
  signs in again the next day.
- **Verification emails.** Cognito's built-in sender is limited to about 50 emails a day (sign-up
  codes and password resets). Before a real launch, verify a sender address in Amazon SES and
  switch the customer user pool to it; the place is marked in `customer-auth.ts`.
- **Customer passwords** need 8 characters with a lower-case letter and a number. Admin passwords
  need 12 with upper and lower case and a number.

## Remove everything

```bash
cd infra && npx cdk destroy --profile <name>
```

This removes everything except the DynamoDB table, the pictures bucket and the customer accounts
(the customer user pool), which are kept on purpose. To delete the table too, turn off its deletion
protection in the DynamoDB console and delete it there; empty and delete the bucket in the S3
console; delete the user pool in the Cognito console. If you turned on deployment from GitHub, also
remove its role as described above.
