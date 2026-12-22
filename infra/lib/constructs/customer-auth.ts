import { Duration, RemovalPolicy } from 'aws-cdk-lib';
import * as cognito from 'aws-cdk-lib/aws-cognito';
import { Construct } from 'constructs';

/**
 * Customer accounts with Amazon Cognito. Anyone can create an account with an email address and a
 * password; Cognito emails a code to confirm the address. An account is optional: guests can
 * order without one.
 *
 * Customers live in their own user pool, separate from admins, on purpose. Anyone can sign up
 * here, so nothing issued by this pool may ever count as an admin sign-in, and keeping the pools
 * apart makes that impossible rather than a rule someone has to remember.
 */
export class CustomerAuth extends Construct {
  readonly userPool: cognito.UserPool;
  readonly webClient: cognito.UserPoolClient;

  constructor(scope: Construct, id: string) {
    super(scope, id);

    this.userPool = new cognito.UserPool(this, 'Customers', {
      selfSignUpEnabled: true,
      signInAliases: { email: true },
      signInCaseSensitive: false, // Asha@Example.com and asha@example.com are the same person
      autoVerify: { email: true },
      userVerification: {
        emailStyle: cognito.VerificationEmailStyle.CODE,
        emailSubject: 'Your Fresh Basket verification code',
        emailBody: 'Your Fresh Basket verification code is {####}',
      },
      // Lighter than the admin pool's rules: a shopper's account can see that shopper's orders
      // and nothing else. Tighten this, or add MFA, if accounts ever hold payment details.
      passwordPolicy: { minLength: 8, requireLowercase: true, requireDigits: true, requireUppercase: false, requireSymbols: false },
      mfa: cognito.Mfa.OFF,
      accountRecovery: cognito.AccountRecovery.EMAIL_ONLY,
      // Customer accounts are data: deleting the stack keeps them.
      removalPolicy: RemovalPolicy.RETAIN,
    });
    // Cognito's built-in email sender is limited to about 50 messages a day, which covers
    // verification codes while the shop is small. Before a real launch, verify a sender address
    // in Amazon SES and set `email: cognito.UserPoolEmail.withSES({...})` above.

    this.webClient = this.userPool.addClient('Web', {
      generateSecret: false, // a browser can't keep a secret
      authFlows: { userPassword: true },
      preventUserExistenceErrors: true, // a wrong email and a wrong password look the same
      enableTokenRevocation: true,
      // The website keeps only the ID token and asks the customer to sign in again after a day.
      idTokenValidity: Duration.days(1),
      accessTokenValidity: Duration.days(1),
      refreshTokenValidity: Duration.days(1),
    });

    // TODO(sso): PLACEHOLDER for "Continue with Google / Facebook / Apple". Nothing below is
    // deployed yet. To add it:
    //
    //   1. Create an OAuth app with each provider (Google Cloud console, Meta for Developers,
    //      Apple Developer). Store each client secret in AWS Secrets Manager, not in this file.
    //   2. Give the user pool a hosted sign-in address:
    //        const domain = this.userPool.addDomain('Domain', { cognitoDomain: { domainPrefix: 'fresh-basket' } });
    //      and register `${domain.baseUrl()}/oauth2/idpresponse` as the redirect address with
    //      each provider.
    //   3. Register the providers, for example:
    //        const google = new cognito.UserPoolIdentityProviderGoogle(this, 'Google', {
    //          userPool: this.userPool,
    //          clientId: '<google client id>',
    //          clientSecretValue: SecretValue.secretsManager('grocery/google-client-secret'),
    //          scopes: ['openid', 'email', 'profile'],
    //          attributeMapping: { email: cognito.ProviderAttribute.GOOGLE_EMAIL },
    //        });
    //      UserPoolIdentityProviderFacebook and UserPoolIdentityProviderApple work the same way.
    //   4. On the app client above, add:
    //        supportedIdentityProviders: [COGNITO, GOOGLE, FACEBOOK, APPLE],
    //        oAuth: { flows: { authorizationCodeGrant: true }, scopes: [OPENID, EMAIL],
    //                 callbackUrls: ['https://<shop address>/'], logoutUrls: ['https://<shop address>/'] },
    //      and make the client depend on the providers (this.webClient.node.addDependency(google)).
    //   5. In the website, finish signInWithProvider() in frontend/src/services/customerAuth.js:
    //      send the browser to `${domain}/oauth2/authorize` using the authorization code flow
    //      with PKCE, then swap the returned code for tokens at `${domain}/oauth2/token`.
    //      Add the domain to connect-src in StaticSite.java's Content-Security-Policy.
    //   6. The same email can then exist once per provider. Decide whether to link them
    //      (Cognito's AdminLinkProviderForUser, from a pre-sign-up trigger) before going live.
  }
}
