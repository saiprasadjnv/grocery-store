import { Duration, RemovalPolicy } from 'aws-cdk-lib';
import * as cognito from 'aws-cdk-lib/aws-cognito';
import { Construct } from 'constructs';

/**
 * Admin sign-in with Amazon Cognito. Nobody can sign themselves up: an admin is invited by email
 * (scripts/create-admin.sh) and chooses a password on first sign-in. Anyone in this user pool is
 * an admin of the shop.
 */
export class AdminAuth extends Construct {
  readonly userPool: cognito.UserPool;
  readonly webClient: cognito.UserPoolClient;

  constructor(scope: Construct, id: string) {
    super(scope, id);

    this.userPool = new cognito.UserPool(this, 'Admins', {
      selfSignUpEnabled: false,
      signInAliases: { email: true },
      passwordPolicy: { minLength: 12, requireDigits: true, requireLowercase: true, requireUppercase: true, requireSymbols: false },
      // Admins may add an authenticator app. Making it compulsory needs an enrolment screen first.
      mfa: cognito.Mfa.OPTIONAL,
      mfaSecondFactor: { otp: true, sms: false },
      accountRecovery: cognito.AccountRecovery.EMAIL_ONLY,
      removalPolicy: RemovalPolicy.DESTROY,
    });

    this.webClient = this.userPool.addClient('Web', {
      generateSecret: false, // a browser can't keep a secret
      authFlows: { userPassword: true },
      preventUserExistenceErrors: true,
      idTokenValidity: Duration.hours(8), // one working day, then sign in again
      accessTokenValidity: Duration.hours(8),
    });
  }
}
