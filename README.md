# Fresh Basket: a small grocery shop on AWS

A working online grocery shop: customers browse, check delivery to their PIN code and order with
cash on delivery; the shop owner manages products, stock, delivery areas and orders from an admin
screen.

- **Frontend:** Vue 3 (Vite), one responsive web app for phones and desktops
- **Backend:** Java 21 on AWS Lambda, no framework
- **Data:** one DynamoDB table
- **Admin sign-in:** Amazon Cognito
- **Infrastructure:** AWS CDK (TypeScript)

Nothing runs while the shop is idle, so it costs close to nothing at small scale.
The reasoning behind the design, and how it differs from the original plan, is in
[docs/DESIGN.md](docs/DESIGN.md).

## How it fits together

```mermaid
flowchart LR
  B["Browser<br/>(Vue app)"] -->|HTTPS| G["API Gateway"]
  B -.->|optional| CF["CloudFront CDN"] -.-> G
  G -->|"/api/admin/*"| C["Cognito<br/>checks admin token"]
  G --> L["Lambda function<br/>Java 21"]
  L --> D[("DynamoDB")]
```

One Lambda function serves both the website and the API (`/api/*`), so there is a single address
and a single thing to deploy.

## What's in the repository

```
backend/    Java API and website host (Maven)
  src/main/java/com/grocery/
    Handler.java      Lambda entry point
    ApiRoutes.java    every API address in one place
    domain/           records (Product, Order, ...), order statuses, input validation
    service/          catalog, checkout, orders, delivery areas, audit log
    store/            DynamoDB access
    http/             router, request parsing, static website
    error/            ApiException
  src/test/           unit tests
frontend/   Vue storefront and admin screens (Vite)
  src/views/          Shop, Cart, Track order, Admin
  src/components/     quantity stepper, admin tabs
  src/services/       API client, Cognito sign-in
  src/stores/         cart, catalog
  tests/              component tests
infra/      AWS CDK app
  lib/grocery-stack.ts        the shop's stack
  lib/deploy-access-stack.ts  optional: the role GitHub Actions deploys with
  lib/constructs/             database, admin sign-in, backend, optional CDN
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

Cognito emails a temporary password. Sign in at `<shop address>/#/admin` and choose your own.

### Check a deployment

```bash
scripts/smoke_test.py --profile <name>          # read-only, safe on a live shop
scripts/smoke_test.py --profile <name> --full   # also runs test orders through the whole workflow
```

`--full` creates a temporary admin, product, delivery area and two orders, and deletes all of them
when it finishes.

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
- See the delivery fee and delivery window for their PIN code before ordering; unserved PIN codes can't order.
- Pay cash on delivery. No account is needed.
- Track an order with its order ID and phone number.
- Report an item that was wrong, damaged, expired, missing or not delivered.

**Admins**

- Move orders through Placed → Accepted → Packed → Dispatched → Delivered, or cancel them.
  Dispatching records the courier and tracking reference. Cancelling before dispatch puts stock back.
- Add and edit products, prices and stock; hide products from the shop.
- Manage delivery PIN codes, fees and delivery windows.
- Resolve reported problems as refund, replacement or rejected.
- See a log of every admin change.

**Not built yet:** online payment (UPI, cards), customer accounts, SMS or WhatsApp notifications,
photo upload (products take a photo link or an emoji), a screen for admins to set up an
authenticator app. See [docs/DESIGN.md](docs/DESIGN.md) for how each would be added.

## Operating notes

- **Data safety.** The orders table can be restored to any minute of the last 35 days
  (point-in-time recovery), has deletion protection, and is kept if the stack is deleted.
- **Alarms.** Two CloudWatch alarms watch for failing requests. They notify nobody until you add
  an action (for example an SNS email subscription) in the CloudWatch console.
- **Request limit.** API Gateway allows 50 requests a second (bursts of 100).
- **Simultaneous requests.** A new AWS account lets Lambda handle 10 requests at the same moment.
  That is plenty for a small shop. AWS raises the limit as usage grows, and you can ask for more in
  the Service Quotas console (Lambda, "Concurrent executions").
- **Money** is stored in paise. The admin screen takes and shows rupees.

## Remove everything

```bash
cd infra && npx cdk destroy --profile <name>
```

This removes everything except the DynamoDB table, which is kept on purpose. To delete the table
too, turn off its deletion protection in the DynamoDB console and delete it there. If you turned on
deployment from GitHub, also remove its role as described above.
