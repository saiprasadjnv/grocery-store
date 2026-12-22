import { App } from 'aws-cdk-lib';
import { DeployAccessStack } from '../lib/deploy-access-stack';
import { GroceryStack } from '../lib/grocery-stack';

const app = new App();

// The account and Region come from the AWS credentials you deploy with (--profile, or GitHub Actions).
const env = { account: process.env.CDK_DEFAULT_ACCOUNT, region: process.env.CDK_DEFAULT_REGION };

new GroceryStack(app, 'GroceryStore', {
  description: 'Grocery store: Vue storefront and Java API on Lambda, with DynamoDB and Cognito',
  env,
  // Put CloudFront in front once AWS has verified the account:  cdk deploy -c cdn=true
  cdn: [true, 'true'].includes(app.node.tryGetContext('cdn')),
});

// Optional: lets GitHub Actions deploy. scripts/setup-cd.sh creates it and supplies the subject.
const githubSubject = app.node.tryGetContext('githubSubject');
if (githubSubject) {
  new DeployAccessStack(app, 'GroceryStoreDeployAccess', {
    description: 'Grocery store: lets GitHub Actions deploy, with no AWS keys stored in GitHub',
    env,
    githubSubject,
  });
}
