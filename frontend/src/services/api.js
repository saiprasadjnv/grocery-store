export class ApiError extends Error {
  constructor(status, body) {
    super(body?.message || 'Something went wrong. Please try again.');
    this.status = status;
    this.body = body || {};
  }
}

/**
 * Calls the backend.
 *
 * @param signIn whose sign-in to send, for paths that need one: `adminSignIn` (services/adminAuth.js)
 *               for /admin/..., `customerSignIn` (services/customerAuth.js) for /account/....
 *               Leave it out for everything a guest can do.
 */
export async function api(path, { method = 'GET', body, signIn } = {}) {
  const headers = {};
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (signIn) headers.Authorization = `Bearer ${signIn.token}`;

  let res;
  try {
    res = await fetch(`/api${path}`, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  } catch {
    throw new ApiError(0, { message: 'No connection. Check your internet and try again.' });
  }
  let data = null;
  try {
    data = await res.json();
  } catch {
    /* no JSON body */
  }
  if (res.status === 401 && signIn) {
    signIn.signOut();
    throw new ApiError(401, { message: 'Your session has ended. Please sign in again.' });
  }
  if (res.status === 429) throw new ApiError(429, { message: 'Too many requests. Please wait a moment and try again.' });
  if (!res.ok) throw new ApiError(res.status, data);
  return data;
}
