// Customer accounts: create one, confirm the email address, sign in, reset a forgotten password.
// An account is optional. Guests can order without one and track by order ID.
import { reactive } from 'vue';
import { claims, cognito } from './cognito';

const STORAGE_KEY = 'customerSession';
const CLIENT = 'customerClientId';

/** The signed-in customer. token is null when nobody is signed in. */
export const account = reactive({ token: null, email: null });

/** Cognito's errors, in words a shopper can act on. */
const MESSAGES = {
  UsernameExistsException: 'An account with this email already exists. Sign in instead.',
  InvalidPasswordException: 'Choose a password with at least 8 characters, including a lower-case letter and a number.',
  NotAuthorizedException: 'Incorrect email or password.',
  UserNotFoundException: 'Incorrect email or password.',
  CodeMismatchException: "That code isn't right. Check the email and try again.",
  ExpiredCodeException: 'That code has expired. Ask for a new one.',
  LimitExceededException: 'Too many attempts. Please wait a few minutes and try again.',
  TooManyRequestsException: 'Too many attempts. Please wait a few minutes and try again.',
  TooManyFailedAttemptsException: 'Too many attempts. Please wait a few minutes and try again.',
};

async function call(action, payload) {
  try {
    return await cognito(CLIENT, action, payload);
  } catch (e) {
    throw friendly(e);
  }
}

function friendly(e) {
  const error = new Error(MESSAGES[e.type] || e.message);
  error.type = e.type;
  return error;
}

let expiry;
function start(token) {
  const { email, exp } = claims(token);
  account.token = token;
  account.email = email;
  // Only the sign-in token is kept, and it lasts a day: after that the customer signs in again.
  localStorage.setItem(STORAGE_KEY, token);
  clearTimeout(expiry);
  expiry = setTimeout(signOut, Math.max(0, exp * 1000 - Date.now()));
}

export function signOut() {
  account.token = null;
  account.email = null;
  clearTimeout(expiry);
  localStorage.removeItem(STORAGE_KEY);
}

/** Pass as `signIn` to api() for the /account/... paths. */
export const customerSignIn = {
  get token() {
    return account.token;
  },
  signOut,
};

/** Creates an account. Cognito emails a six-digit code, which confirmSignUp() needs. */
export async function signUp(email, password) {
  const address = email.trim();
  await call('SignUp', { Username: address, Password: password, UserAttributes: [{ Name: 'email', Value: address }] });
}

export async function confirmSignUp(email, code) {
  await call('ConfirmSignUp', { Username: email.trim(), ConfirmationCode: code.trim() });
}

export async function resendCode(email) {
  await call('ResendConfirmationCode', { Username: email.trim() });
}

/** Signs in. Returns { needsConfirmation: true } if the email address has not been confirmed yet. */
export async function signIn(email, password) {
  let data;
  try {
    data = await cognito(CLIENT, 'InitiateAuth', {
      AuthFlow: 'USER_PASSWORD_AUTH',
      AuthParameters: { USERNAME: email.trim(), PASSWORD: password },
    });
  } catch (e) {
    if (e.type === 'UserNotConfirmedException') return { needsConfirmation: true };
    throw friendly(e);
  }
  if (!data.AuthenticationResult) throw new Error('This sign-in step is not supported here.');
  start(data.AuthenticationResult.IdToken);
  return {};
}

/** Emails a code for choosing a new password. */
export async function forgotPassword(email) {
  await call('ForgotPassword', { Username: email.trim() });
}

export async function resetPassword(email, code, newPassword) {
  await call('ConfirmForgotPassword', { Username: email.trim(), ConfirmationCode: code.trim(), Password: newPassword });
}

// TODO(sso): PLACEHOLDER for "Continue with Google / Facebook / Apple". Not built yet.
// Once the providers are registered on the customer user pool (the steps are in
// infra/lib/constructs/customer-auth.ts), finish signInWithProvider():
//   1. Create a random PKCE code verifier, keep it in sessionStorage, and send the browser to
//      `${domain}/oauth2/authorize?identity_provider=<provider>&response_type=code&client_id=...
//       &redirect_uri=...&scope=openid+email&code_challenge=...&code_challenge_method=S256`.
//   2. When the shop loads with ?code=... in its address, POST it with the verifier to
//      `${domain}/oauth2/token`, then call start() with the id_token that comes back.
//   3. Show a button per provider in components/AccountForms.vue (the note there marks the spot).
export const SSO_PROVIDERS = ['Google', 'Facebook', 'Apple'];

export function signInWithProvider(provider) {
  throw new Error(`Sign-in with ${provider} is not available yet.`);
}

// Pick up a session from an earlier visit.
try {
  const saved = localStorage.getItem(STORAGE_KEY);
  if (saved && claims(saved).exp * 1000 > Date.now() + 60_000) start(saved);
  else localStorage.removeItem(STORAGE_KEY);
} catch {
  localStorage.removeItem(STORAGE_KEY);
}
