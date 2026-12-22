import { App } from 'aws-cdk-lib';
import { GroceryStack } from '../lib/grocery-stack';

const app = new App();

// The account and Region come from the AWS profile you deploy with (--profile).
new GroceryStack(app, 'GroceryStore', {
  description: 'Grocery store: Vue storefront and Java API on Lambda, with DynamoDB and Cognito',
  env: { account: process.env.CDK_DEFAULT_ACCOUNT, region: process.env.CDK_DEFAULT_REGION },
  // Put CloudFront in front once AWS has verified the account:  cdk deploy -c cdn=true
  cdn: [true, 'true'].includes(app.node.tryGetContext('cdn')),
});
