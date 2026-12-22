// Admin sign-in. Admins are invited (scripts/create-admin.sh); nobody can sign themselves up.
import { reactive } from 'vue';
import { claims, cognito } from './cognito';

const STORAGE_KEY = 'adminSession';
export const session = reactive({ token: null, email: null });

let expiry;
function start(token) {
  const { email, exp } = claims(token);
  session.token = token;
  session.email = email;
  // Kept for this browser tab only: closing the tab signs the admin out.
  sessionStorage.setItem(STORAGE_KEY, token);
  clearTimeout(expiry);
  expiry = setTimeout(signOut, Math.max(0, exp * 1000 - Date.now()));
}

export function signOut() {
  session.token = null;
  session.email = null;
  clearTimeout(expiry);
  sessionStorage.removeItem(STORAGE_KEY);
}

/** Pass as `signIn` to api() for the /admin/... paths. */
export const adminSignIn = {
  get token() {
    return session.token;
  },
  signOut,
};

/** Returns { newPasswordRequired, session } on a first sign-in with a temporary password. */
export async function signIn(email, password) {
  const data = await cognito('adminClientId', 'InitiateAuth', {
    AuthFlow: 'USER_PASSWORD_AUTH',
    AuthParameters: { USERNAME: email.trim(), PASSWORD: password },
  });
  if (data.ChallengeName === 'NEW_PASSWORD_REQUIRED') return { newPasswordRequired: true, session: data.Session };
  if (!data.AuthenticationResult) throw new Error(`This sign-in step is not supported here (${data.ChallengeName}).`);
  start(data.AuthenticationResult.IdToken);
  return {};
}

export async function completeNewPassword(email, newPassword, cognitoSession) {
  const data = await cognito('adminClientId', 'RespondToAuthChallenge', {
    ChallengeName: 'NEW_PASSWORD_REQUIRED',
    Session: cognitoSession,
    ChallengeResponses: { USERNAME: email.trim(), NEW_PASSWORD: newPassword },
  });
  if (!data.AuthenticationResult) throw new Error('Could not finish signing in. Please try again.');
  start(data.AuthenticationResult.IdToken);
}

// Pick up a session from earlier in this browser tab.
try {
  const saved = sessionStorage.getItem(STORAGE_KEY);
  if (saved && claims(saved).exp * 1000 > Date.now() + 60_000) start(saved);
  else sessionStorage.removeItem(STORAGE_KEY);
} catch {
  sessionStorage.removeItem(STORAGE_KEY);
}
