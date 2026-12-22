import * as fs from 'fs';
import * as path from 'path';
import { Annotations, Duration, RemovalPolicy } from 'aws-cdk-lib';
import * as apigwv2 from 'aws-cdk-lib/aws-apigatewayv2';
import { HttpUserPoolAuthorizer } from 'aws-cdk-lib/aws-apigatewayv2-authorizers';
import { HttpLambdaIntegration } from 'aws-cdk-lib/aws-apigatewayv2-integrations';
import * as cloudwatch from 'aws-cdk-lib/aws-cloudwatch';
import * as cognito from 'aws-cdk-lib/aws-cognito';
import * as dynamodb from 'aws-cdk-lib/aws-dynamodb';
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as logs from 'aws-cdk-lib/aws-logs';
import { Construct } from 'constructs';
import { Pictures } from './pictures';

const JAR = path.join(__dirname, '../../../backend/target/grocery-api.jar');

/** A Cognito user pool and the app client the website signs in with. */
export interface SignIn {
  readonly userPool: cognito.IUserPool;
  readonly webClient: cognito.IUserPoolClient;
}

export interface BackendProps {
  readonly table: dynamodb.ITable;
  readonly admins: SignIn;
  readonly customers: SignIn;
  readonly pictures: Pictures;
}

/**
 * The Java function and the HTTPS address in front of it. The jar contains the API and the built
 * website (scripts/build.sh makes it), so both always ship together.
 */
export class Backend extends Construct {
  readonly httpApi: apigwv2.HttpApi;
  readonly fn: lambda.Function;

  constructor(scope: Construct, id: string, props: BackendProps) {
    super(scope, id);

    if (!fs.existsSync(JAR)) throw new Error(`${JAR} not found. Run scripts/build.sh first.`);

    this.fn = new lambda.Function(this, 'Function', {
      description: 'Grocery store API and website',
      runtime: lambda.Runtime.JAVA_21,
      architecture: lambda.Architecture.ARM_64, // cheaper per millisecond than x86
      handler: 'com.grocery.Handler::handleRequest',
      code: lambda.Code.fromAsset(JAR),
      memorySize: 1024, // more memory also means more CPU, which Java start-up needs
      timeout: Duration.seconds(15),
      // SnapStart saves the function after start-up and resumes from there: fast first requests, free for Java.
      snapStart: lambda.SnapStartConf.ON_PUBLISHED_VERSIONS,
      environment: {
        TABLE_NAME: props.table.tableName,
        // The function tells admins from customers by which user pool issued the sign-in token.
        ADMIN_USER_POOL_ID: props.admins.userPool.userPoolId,
        ADMIN_CLIENT_ID: props.admins.webClient.userPoolClientId,
        CUSTOMER_USER_POOL_ID: props.customers.userPool.userPoolId,
        CUSTOMER_CLIENT_ID: props.customers.webClient.userPoolClientId,
        // Where admins' product pictures are saved, and the address shoppers load them from.
        PICTURE_BUCKET: props.pictures.bucket.bucketName,
        PICTURE_BASE_URL: props.pictures.baseUrl,
      },
      logGroup: new logs.LogGroup(this, 'Logs', {
        retention: logs.RetentionDays.ONE_MONTH,
        removalPolicy: RemovalPolicy.DESTROY,
      }),
    });
    Annotations.of(this.fn).acknowledgeWarning('@aws-cdk/aws-lambda:snapStartRequirePublish');
    props.table.grantReadWriteData(this.fn);
    props.pictures.grantManage(this.fn);

    // SnapStart only applies to published versions, so traffic goes to an alias of the latest one.
    const live = new lambda.Alias(this, 'Live', { aliasName: 'live', version: this.fn.currentVersion });
    const integration = new HttpLambdaIntegration('Function', live);

    this.httpApi = new apigwv2.HttpApi(this, 'HttpApi', {
      apiName: 'grocery-store',
      description: 'Grocery store website and API',
      defaultIntegration: integration, // everything that is not /api/* is the website
    });
    this.httpApi.addRoutes({ path: '/api/{proxy+}', methods: [apigwv2.HttpMethod.ANY], integration });
    // API Gateway rejects /api/admin/* calls without a valid admin token before they reach the function.
    this.httpApi.addRoutes({
      path: '/api/admin/{proxy+}',
      methods: [apigwv2.HttpMethod.ANY],
      integration,
      authorizer: new HttpUserPoolAuthorizer('Admins', props.admins.userPool, { userPoolClients: [props.admins.webClient] }),
    });
    // The same for /api/account/*, which needs a signed-in customer. Each route accepts tokens
    // from its own user pool only, so a customer's token is refused on the admin routes.
    this.httpApi.addRoutes({
      path: '/api/account/{proxy+}',
      methods: [apigwv2.HttpMethod.ANY],
      integration,
      authorizer: new HttpUserPoolAuthorizer('Customers', props.customers.userPool, { userPoolClients: [props.customers.webClient] }),
    });

    // A ceiling on request rate: protects the shop from floods and you from a surprise bill.
    (this.httpApi.defaultStage!.node.defaultChild as apigwv2.CfnStage).defaultRouteSettings = {
      throttlingRateLimit: 50,
      throttlingBurstLimit: 100,
    };

    new cloudwatch.Alarm(this, 'FunctionErrors', {
      alarmDescription: 'The grocery store function is failing requests',
      metric: this.fn.metricErrors({ period: Duration.minutes(5), statistic: 'Sum' }),
      threshold: 1,
      evaluationPeriods: 1,
      treatMissingData: cloudwatch.TreatMissingData.NOT_BREACHING,
    });
    new cloudwatch.Alarm(this, 'ServerErrors', {
      alarmDescription: 'The grocery store is answering with server errors (5xx)',
      metric: this.httpApi.metricServerError({ period: Duration.minutes(5), statistic: 'Sum' }),
      threshold: 5,
      evaluationPeriods: 1,
      treatMissingData: cloudwatch.TreatMissingData.NOT_BREACHING,
    });
  }
}
