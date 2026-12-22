import { CfnOutput, Duration, Stack, StackProps } from 'aws-cdk-lib';
import * as iam from 'aws-cdk-lib/aws-iam';
import { Construct } from 'constructs';

const GITHUB = 'token.actions.githubusercontent.com';

export interface DeployAccessStackProps extends StackProps {
  /**
   * Who may deploy: the exact "subject" GitHub sends for one branch of one repository, for example
   * repo:owner/name:ref:refs/heads/main. scripts/setup-cd.sh works it out for you.
   */
  readonly githubSubject: string;
  /** Change only if this account was bootstrapped for CDK with a custom qualifier. */
  readonly bootstrapQualifier?: string;
}

/**
 * Lets GitHub Actions deploy the shop without any AWS keys stored in GitHub.
 *
 * GitHub signs a short-lived token for each workflow run that says which repository and branch
 * the run belongs to. AWS checks the signature and, only if the run is the one named in
 * githubSubject, hands back credentials for DeployRole that last an hour.
 *
 * DeployRole itself can do one thing: use the two roles "cdk bootstrap" created for deploying
 * (upload files, run CloudFormation). It is a separate stack from the shop so that a deployment
 * from GitHub never changes the rule that says who may deploy.
 */
export class DeployAccessStack extends Stack {
  constructor(scope: Construct, id: string, props: DeployAccessStackProps) {
    super(scope, id, props);

    const subject = props.githubSubject;
    if (!/^repo:[^*?\s]+:ref:refs\/heads\/[^*?\s]+$/.test(subject)) {
      throw new Error(
        `githubSubject must name exactly one repository and branch, like repo:owner/name:ref:refs/heads/main, without wildcards. Got: ${subject}`,
      );
    }

    // An AWS account can hold only one sign-in provider for GitHub. If yours already has one,
    // remove this resource and use its ARN below instead.
    const github = new iam.CfnOIDCProvider(this, 'GitHub', {
      url: `https://${GITHUB}`,
      clientIdList: ['sts.amazonaws.com'],
    });

    const role = new iam.Role(this, 'DeployRole', {
      roleName: 'GroceryStoreGitHubDeploy',
      description: `Deploys the grocery store from GitHub Actions (${subject})`,
      maxSessionDuration: Duration.hours(1),
      assumedBy: new iam.WebIdentityPrincipal(github.attrArn, {
        StringEquals: {
          [`${GITHUB}:aud`]: 'sts.amazonaws.com',
          [`${GITHUB}:sub`]: subject,
        },
      }),
    });

    const qualifier = props.bootstrapQualifier ?? 'hnb659fds';
    role.addToPolicy(
      new iam.PolicyStatement({
        sid: 'UseCdkBootstrapRoles',
        actions: ['sts:AssumeRole'],
        resources: ['deploy-role', 'file-publishing-role'].map(
          (name) => `arn:${this.partition}:iam::${this.account}:role/cdk-${qualifier}-${name}-${this.account}-${this.region}`,
        ),
      }),
    );

    new CfnOutput(this, 'DeployRoleArn', { description: 'The role GitHub Actions deploys with', value: role.roleArn });
    new CfnOutput(this, 'Region', { value: this.region });
    new CfnOutput(this, 'AllowedSubject', { description: 'The only GitHub workflow runs that may use the role', value: subject });
  }
}
