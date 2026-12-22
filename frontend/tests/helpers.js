// Test helpers: a stand-in for the backend, and sample records shaped like the real API's.
import { vi } from 'vitest';

export const reply = (status, body) => ({ __status: status, body });

/** What the site's /config.json says: where admins and customers sign in. */
export const config = { region: 'us-east-2', adminClientId: 'admin123', customerClientId: 'customer456' };

/** A Cognito error reply, e.g. cognitoError('NotAuthorizedException', 'Incorrect username or password.'). */
export const cognitoError = (type, message) => reply(400, { __type: type, message });

/** Something shaped like a Cognito sign-in token: three dot-separated parts, the middle one holding the claims. */
export function fakeToken(email, lifetimeSeconds = 3600) {
  const claims = { sub: 'account-1', email, exp: Math.floor(Date.now() / 1000) + lifetimeSeconds };
  const middle = btoa(JSON.stringify(claims)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return `header.${middle}.signature`;
}

/**
 * Replaces fetch. `routes` maps "METHOD /path" to a response body, a reply(status, body), or a
 * function of the request body returning either. Calls to Cognito are keyed "COGNITO <Action>",
 * for example "COGNITO SignUp". Returns the list of calls made, for assertions.
 */
export function fakeBackend(routes) {
  const calls = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url, init = {}) => {
      const method = init.method || 'GET';
      const body = init.body ? JSON.parse(init.body) : undefined;
      const headers = init.headers || {};
      const toCognito = url.startsWith('https://cognito-idp.');
      const key = toCognito ? `COGNITO ${headers['X-Amz-Target'].split('.').pop()}` : `${method} ${url}`;
      calls.push({ method, url, body, headers, key });
      let result = routes[key];
      if (result === undefined && key === 'GET /config.json') result = config;
      if (result === undefined) result = reply(404, { message: `No fake for ${key}` });
      if (typeof result === 'function') result = result(body);
      const status = result?.__status || 200;
      const data = result?.__status ? result.body : result;
      return { ok: status >= 200 && status < 300, status, json: async () => data };
    }),
  );
  return calls;
}

export const button = (wrapper, text) => wrapper.findAll('button').find((b) => b.text().includes(text));

export const products = [
  { id: 'p-milk', sku: 'DAI-001', title: 'Toned Milk', category: 'Dairy & Eggs', unit: '500 ml', price: 2800, stock: 50, active: true, emoji: '🥛', imageUrl: '' },
  { id: 'p-mango', sku: 'FRU-003', title: 'Mango', category: 'Fruits', unit: '1 kg', price: 12000, stock: 0, active: true, emoji: '🥭', imageUrl: '' },
  { id: 'p-rice', sku: 'STA-001', title: 'Sona Masoori Rice', category: 'Staples', unit: '5 kg', price: 32050, stock: 2, active: true, emoji: '🍚', imageUrl: '' },
];

export const order = {
  id: 'GR-TQFE8X-BFZY-K7M2',
  status: 'PLACED',
  paymentMethod: 'COD',
  paymentStatus: 'PENDING',
  customer: { name: 'Asha Rao', phone: '9876543210', address: '12 MG Road, Bengaluru', pin: '560001' },
  items: [{ productId: 'p-milk', title: 'Toned Milk', unit: '500 ml', emoji: '🥛', unitPrice: 2800, qty: 2, lineTotal: 5600 }],
  subtotal: 5600,
  deliveryFee: 3000,
  total: 8600,
  eta: 'Same day, 4-8 pm',
  createdAt: '2026-12-21T10:00:00.000Z',
  updatedAt: '2026-12-21T10:00:00.000Z',
  history: [{ at: '2026-12-21T10:00:00.000Z', status: 'PLACED', by: 'you' }],
};

export const quote = {
  pin: '560001',
  serviceable: true,
  eta: 'Same day, 4-8 pm',
  items: order.items,
  problems: [],
  subtotal: 5600,
  deliveryFee: 3000,
  total: 8600,
  ok: true,
};
