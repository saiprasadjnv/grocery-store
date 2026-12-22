import { CfnOutput, Stack, StackProps } from 'aws-cdk-lib';
import { Construct } from 'constructs';
import { AdminAuth } from './constructs/admin-auth';
import { Backend } from './constructs/backend';
import { Cdn } from './constructs/cdn';
import { CustomerAuth } from './constructs/customer-auth';
import { Database } from './constructs/database';
import { Pictures } from './constructs/pictures';

export interface GroceryStackProps extends StackProps {
  /** Put a CloudFront CDN in front of the site. Needs an AWS account that CloudFront has verified. */
  readonly cdn: boolean;
}

/**
 * The whole shop:
 *
 *   browser -> [CloudFront, optional] -> API Gateway -> one Java Lambda function -> DynamoDB
 *                                                  \-> Cognito checks sign-in: admins for /api/admin/*,
 *                                                      customers for /api/account/* (two separate user pools)
 *   browser -> API Gateway (pictures) -> private S3 bucket of product pictures
 *
 * The function serves both the website and the API, so there is one thing to deploy.
 */
export class GroceryStack extends Stack {
  constructor(scope: Construct, id: string, props: GroceryStackProps) {
    super(scope, id, props);

    const database = new Database(this, 'Database');
    const auth = new AdminAuth(this, 'AdminAuth');
    const customers = new CustomerAuth(this, 'CustomerAuth');
    const pictures = new Pictures(this, 'Pictures');
    const backend = new Backend(this, 'Backend', { table: database.table, admins: auth, customers, pictures });
    const cdn = props.cdn ? new Cdn(this, 'Cdn', { httpApi: backend.httpApi }) : undefined;

    new CfnOutput(this, 'SiteUrl', {
      description: 'Open this address to use the shop',
      value: cdn ? `https://${cdn.distribution.distributionDomainName}` : backend.httpApi.apiEndpoint,
    });
    new CfnOutput(this, 'ApiGatewayUrl', { value: backend.httpApi.apiEndpoint });
    new CfnOutput(this, 'UserPoolId', { description: 'Where admin accounts live', value: auth.userPool.userPoolId });
    new CfnOutput(this, 'UserPoolClientId', { value: auth.webClient.userPoolClientId });
    new CfnOutput(this, 'CustomerUserPoolId', { description: 'Where customer accounts live', value: customers.userPool.userPoolId });
    new CfnOutput(this, 'CustomerUserPoolClientId', { value: customers.webClient.userPoolClientId });
    new CfnOutput(this, 'TableName', { value: database.table.tableName });
    new CfnOutput(this, 'PictureBucketName', { description: 'Where product pictures are kept', value: pictures.bucket.bucketName });
    new CfnOutput(this, 'PictureBaseUrl', { description: 'Product pictures are served from here', value: pictures.baseUrl });
  }
}
