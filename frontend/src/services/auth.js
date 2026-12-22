// Admin sign-in with Amazon Cognito, called directly over HTTPS (no SDK needed).
import { reactive } from 'vue';

const STORAGE_KEY = 'adminSession';
export const session = reactive({ token: null, email: null });

let config;
async function loadConfig() {
  if (!config) {
    const res = await fetch('/config.json', { cache: 'no-store' });
    if (!res.ok) throw new Error('Sign-in is not set up yet.');
    config = await res.json();
  }
  return config;
}

function claims(token) {
  const payload = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
  return JSON.parse(atob(payload));
}

function start(token) {
  const { email, exp } = claims(token);
  session.token = token;
  session.email = email;
  sessionStorage.setItem(STORAGE_KEY, token);
  // Sign out in this tab when the token runs out.
  setTimeout(signOut, Math.max(0, exp * 1000 - Date.now()));
}

export function signOut() {
  session.token = null;
  session.email = null;
  sessionStorage.removeItem(STORAGE_KEY);
}

async function cognito(action, payload) {
  const { region, userPoolClientId } = await loadConfig();
  let res;
  try {
    res = await fetch(`https://cognito-idp.${region}.amazonaws.com/`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/x-amz-json-1.1',
        'X-Amz-Target': `AWSCognitoIdentityProviderService.${action}`,
      },
      body: JSON.stringify({ ClientId: userPoolClientId, ...payload }),
    });
  } catch {
    throw new Error('No connection. Check your internet and try again.');
  }
  const data = await res.json();
  if (!res.ok) throw new Error(data.message || 'Sign-in failed.');
  return data;
}

/** Returns { newPasswordRequired, session } on a first sign-in with a temporary password. */
export async function signIn(email, password) {
  const data = await cognito('InitiateAuth', {
    AuthFlow: 'USER_PASSWORD_AUTH',
    AuthParameters: { USERNAME: email.trim(), PASSWORD: password },
  });
  if (data.ChallengeName === 'NEW_PASSWORD_REQUIRED') return { newPasswordRequired: true, session: data.Session };
  if (!data.AuthenticationResult) throw new Error(`This sign-in step is not supported here (${data.ChallengeName}).`);
  start(data.AuthenticationResult.IdToken);
  return {};
}

export async function completeNewPassword(email, newPassword, cognitoSession) {
  const data = await cognito('RespondToAuthChallenge', {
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
