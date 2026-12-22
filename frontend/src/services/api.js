import { session, signOut } from './auth';

export class ApiError extends Error {
  constructor(status, body) {
    super(body?.message || 'Something went wrong. Please try again.');
    this.status = status;
    this.body = body || {};
  }
}

/** Calls the backend. Pass admin: true to send the signed-in admin's token. */
export async function api(path, { method = 'GET', body, admin = false } = {}) {
  const headers = {};
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (admin) headers.Authorization = `Bearer ${session.token}`;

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
  if (res.status === 401 && admin) {
    signOut();
    throw new ApiError(401, { message: 'Your session has ended. Please sign in again.' });
  }
  if (res.status === 429) throw new ApiError(429, { message: 'Too many requests. Please wait a moment and try again.' });
  if (!res.ok) throw new ApiError(res.status, data);
  return data;
}
