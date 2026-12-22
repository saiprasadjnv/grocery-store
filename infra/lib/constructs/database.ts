import { RemovalPolicy } from 'aws-cdk-lib';
import * as dynamodb from 'aws-cdk-lib/aws-dynamodb';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as cr from 'aws-cdk-lib/custom-resources';
import { Construct } from 'constructs';
import { seedWrites } from '../seed-data';

/**
 * One DynamoDB table holds everything (products, delivery areas, orders, audit log). You pay per
 * request, so an idle shop costs nothing. Orders are business records, so the table is protected:
 * it can be restored to any minute of the last 35 days, and deleting the stack does not delete it.
 */
export class Database extends Construct {
  readonly table: dynamodb.Table;

  constructor(scope: Construct, id: string) {
    super(scope, id);

    this.table = new dynamodb.Table(this, 'Table', {
      partitionKey: { name: 'pk', type: dynamodb.AttributeType.STRING }, // kind of record
      sortKey: { name: 'sk', type: dynamodb.AttributeType.STRING }, // its ID
      billingMode: dynamodb.BillingMode.PAY_PER_REQUEST,
      timeToLiveAttribute: 'ttl',
      pointInTimeRecoverySpecification: { pointInTimeRecoveryEnabled: true },
      deletionProtection: true,
      removalPolicy: RemovalPolicy.RETAIN,
    });

    // "My orders": finds a signed-in customer's orders without reading everyone's. Only orders
    // that have an accountId appear in it, so guest orders cost nothing here. The sort key is
    // the order ID, which starts with the time, so the newest come first when read in reverse.
    this.table.addGlobalSecondaryIndex({
      indexName: 'byAccount',
      partitionKey: { name: 'accountId', type: dynamodb.AttributeType.STRING },
      sortKey: { name: 'sk', type: dynamodb.AttributeType.STRING },
      projectionType: dynamodb.ProjectionType.ALL,
    });

    // Sample products and delivery areas, written once when the table is first created.
    new cr.AwsCustomResource(this, 'Seed', {
      onCreate: {
        service: 'DynamoDB',
        action: 'transactWriteItems',
        parameters: { TransactItems: seedWrites(this.table.tableName) },
        physicalResourceId: cr.PhysicalResourceId.of('seed-v1'),
      },
      policy: cr.AwsCustomResourcePolicy.fromStatements([
        new iam.PolicyStatement({ actions: ['dynamodb:PutItem'], resources: [this.table.tableArn] }),
      ]),
      installLatestAwsSdk: false,
    });
  }
}
