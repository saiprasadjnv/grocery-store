// Talks to Amazon Cognito directly over HTTPS (no SDK needed). Admins and customers sign in to
// two separate user pools; /config.json says which app client belongs to which.
let config;

export async function loadConfig() {
  if (!config) {
    const res = await fetch('/config.json', { cache: 'no-store' });
    if (!res.ok) throw new Error('Sign-in is not set up yet.');
    config = await res.json();
  }
  return config;
}

/** An error from Cognito. `type` is Cognito's own name for it, for example UsernameExistsException. */
export class CognitoError extends Error {
  constructor(type, message) {
    super(message);
    this.type = type;
  }
}

/**
 * Calls one Cognito action.
 * @param client which app client to use: 'adminClientId' or 'customerClientId'
 */
export async function cognito(client, action, payload) {
  const settings = await loadConfig();
  let res;
  try {
    res = await fetch(`https://cognito-idp.${settings.region}.amazonaws.com/`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/x-amz-json-1.1',
        'X-Amz-Target': `AWSCognitoIdentityProviderService.${action}`,
      },
      body: JSON.stringify({ ClientId: settings[client], ...payload }),
    });
  } catch {
    throw new CognitoError('Network', 'No connection. Check your internet and try again.');
  }
  let data = {};
  try {
    data = await res.json();
  } catch {
    /* no JSON body */
  }
  if (!res.ok) throw new CognitoError(String(data.__type || '').split('#').pop(), data.message || 'Sign-in failed.');
  return data;
}

/** The contents of a sign-in token (who it is for and when it expires). */
export function claims(token) {
  const payload = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
  return JSON.parse(atob(payload));
}
