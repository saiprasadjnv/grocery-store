import { Duration, RemovalPolicy, Stack } from 'aws-cdk-lib';
import * as apigw from 'aws-cdk-lib/aws-apigateway';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as s3 from 'aws-cdk-lib/aws-s3';
import { Construct } from 'constructs';

/** Where product pictures are kept inside the bucket. Nothing outside this folder is ever served. */
const FOLDER = 'products';

// A reply template that produces nothing: the error replies below have no body. (A missing
// picture needs no explanation, and S3's own error text must not reach the public.)
const NO_BODY = '#set($nothing = "")';

/**
 * Product pictures: a private S3 bucket, and a small read-only address that serves them.
 *
 * The bucket is never public. Admins upload through the backend function, which checks each file
 * and is the only thing allowed to write. Shoppers' browsers fetch pictures from an API Gateway
 * address that reads one folder of the bucket with its own narrow role. This does what a CDN
 * would usually do, without needing CloudFront (which a new AWS account can't create until AWS
 * Support has verified it), and it puts a request-rate ceiling in front of the bucket.
 *
 * Picture file names never change once uploaded, so they are served with a one-year cache and
 * each shopper's browser downloads a picture only once.
 */
export class Pictures extends Construct {
  readonly bucket: s3.Bucket;
  /** A picture's address is `${baseUrl}/<file name>`. */
  readonly baseUrl: string;

  constructor(scope: Construct, id: string) {
    super(scope, id);

    this.bucket = new s3.Bucket(this, 'Bucket', {
      blockPublicAccess: s3.BlockPublicAccess.BLOCK_ALL,
      objectOwnership: s3.ObjectOwnership.BUCKET_OWNER_ENFORCED,
      encryption: s3.BucketEncryption.S3_MANAGED,
      enforceSSL: true,
      // Pictures are the shop's content: deleting the stack keeps them.
      removalPolicy: RemovalPolicy.RETAIN,
      lifecycleRules: [{ abortIncompleteMultipartUploadAfter: Duration.days(1) }],
    });

    // The only thing this role can do is read files in the pictures folder. It can't list them.
    //
    // Its trust policy deliberately has no aws:SourceAccount / aws:SourceArn condition. API Gateway
    // does not send those keys when it assumes a role to call an integration, so a condition on
    // them makes every picture request fail with a 500 (tried it). See "Cross-service confused
    // deputy prevention" in the API Gateway developer guide. An API can only be given this role by
    // someone allowed to pass it (iam:PassRole) in this project.
    const reader = new iam.Role(this, 'Reader', {
      description: 'Lets API Gateway read product pictures from the pictures bucket',
      assumedBy: new iam.ServicePrincipal('apigateway.amazonaws.com'),
    });
    reader.addToPolicy(new iam.PolicyStatement({
      actions: ['s3:GetObject'],
      resources: [this.bucket.arnForObjects(`${FOLDER}/*`)],
    }));

    const api = new apigw.RestApi(this, 'Api', {
      restApiName: 'grocery-store-pictures',
      description: 'Serves product pictures from the private pictures bucket',
      endpointTypes: [apigw.EndpointType.REGIONAL],
      binaryMediaTypes: ['*/*'], // pictures are passed through byte for byte
      cloudWatchRole: false,
      deployOptions: {
        stageName: 'pictures',
        // A ceiling on request rate, like the one on the shop's own address.
        throttlingRateLimit: 100,
        throttlingBurstLimit: 200,
      },
    });

    const passThrough = ['Content-Type', 'Cache-Control', 'ETag'];
    const readPicture = new apigw.AwsIntegration({
      service: 's3',
      integrationHttpMethod: 'GET',
      path: `${this.bucket.bucketName}/${FOLDER}/{file}`,
      options: {
        credentialsRole: reader,
        requestParameters: { 'integration.request.path.file': 'method.request.path.file' },
        integrationResponses: [
          {
            statusCode: '200',
            responseParameters: {
              ...Object.fromEntries(passThrough.map((h) => [`method.response.header.${h}`, `integration.response.header.${h}`])),
              // The browser must treat the file as the type we stored it with, never guess.
              'method.response.header.X-Content-Type-Options': "'nosniff'",
            },
          },
          // S3 answers "access denied" for a file that isn't there (the role can't list), so
          // every refusal looks the same from outside: not found. S3's own error text names the
          // bucket and the role, so it is never passed on: the reply is replaced by an empty one.
          // Because this API treats every reply as a file to pass through untouched, replacing
          // one only works if it is first turned back into text (CONVERT_TO_TEXT). Without that,
          // API Gateway answers 500 instead.
          {
            statusCode: '404',
            selectionPattern: '4\\d{2}',
            contentHandling: apigw.ContentHandling.CONVERT_TO_TEXT,
            responseTemplates: { 'application/json': NO_BODY },
          },
          {
            statusCode: '502',
            selectionPattern: '5\\d{2}',
            contentHandling: apigw.ContentHandling.CONVERT_TO_TEXT,
            responseTemplates: { 'application/json': NO_BODY },
          },
        ],
      },
    });
    api.root.addResource('{file}').addMethod('GET', readPicture, {
      requestParameters: { 'method.request.path.file': true },
      methodResponses: [
        {
          statusCode: '200',
          responseParameters: Object.fromEntries(
            [...passThrough, 'X-Content-Type-Options'].map((h) => [`method.response.header.${h}`, true]),
          ),
        },
        { statusCode: '404' },
        { statusCode: '502' },
      ],
    });

    this.baseUrl = `https://${api.restApiId}.execute-api.${Stack.of(this).region}.${Stack.of(this).urlSuffix}/${api.deploymentStage.stageName}`;
  }

  /** Lets the backend function add and remove pictures, and nothing else. */
  grantManage(grantee: iam.IGrantable) {
    grantee.grantPrincipal.addToPrincipalPolicy(new iam.PolicyStatement({
      actions: ['s3:PutObject', 's3:DeleteObject'],
      resources: [this.bucket.arnForObjects(`${FOLDER}/*`)],
    }));
  }
}
