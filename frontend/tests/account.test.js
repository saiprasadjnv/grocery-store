import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import App from '../src/App.vue';
import { account, signInWithProvider, signOut } from '../src/services/customerAuth';
import { clearCart, setQty } from '../src/stores/cart';
import { catalog } from '../src/stores/catalog';
import AccountView from '../src/views/AccountView.vue';
import CartView from '../src/views/CartView.vue';
import { button, cognitoError, fakeBackend, fakeToken, order, products, quote, reply } from './helpers';

const EMAIL = 'asha@example.com';
const TOKEN = fakeToken(EMAIL);

enableAutoUnmount(afterEach);

beforeEach(() => {
  signOut();
  localStorage.clear();
  clearCart();
  Object.assign(catalog, { items: [], loaded: false, loading: false, error: '' });
  window.scrollTo = vi.fn();
});

function signedIn() {
  account.token = TOKEN;
  account.email = EMAIL;
}

const cognitoCall = (calls, action) => calls.find((c) => c.key === `COGNITO ${action}`);

describe('creating an account and signing in', () => {
  async function open(routes) {
    const calls = fakeBackend({ 'GET /api/account/orders': { items: [] }, ...routes });
    const view = mount(AccountView);
    await flushPromises();
    return { view, calls };
  }

  async function fill(view, fields) {
    for (const [selector, value] of Object.entries(fields)) await view.find(selector).setValue(value);
    await view.find('form').trigger('submit');
    await flushPromises();
  }

  it('creates an account, confirms the emailed code, and signs in', async () => {
    const { view, calls } = await open({
      'COGNITO SignUp': { UserConfirmed: false },
      'COGNITO ConfirmSignUp': {},
      'COGNITO InitiateAuth': { AuthenticationResult: { IdToken: TOKEN } },
    });
    expect(view.text()).toContain('Your account');

    await button(view, 'Create account').trigger('click');
    await fill(view, { 'input[type="email"]': ` ${EMAIL} `, 'input[type="password"]': 'basket2026' });
    expect(cognitoCall(calls, 'SignUp').body).toEqual({
      ClientId: 'customer456', // the customers' app client, never the admins'
      Username: EMAIL,
      Password: 'basket2026',
      UserAttributes: [{ Name: 'email', Value: EMAIL }],
    });
    expect(view.text()).toContain(`We've emailed a 6-digit code to ${EMAIL}`);
    expect(account.token).toBeNull(); // not signed in until the email address is confirmed

    await fill(view, { 'input[autocomplete="one-time-code"]': '123456' });
    expect(cognitoCall(calls, 'ConfirmSignUp').body).toEqual({ ClientId: 'customer456', Username: EMAIL, ConfirmationCode: '123456' });
    expect(cognitoCall(calls, 'InitiateAuth').body.AuthParameters).toEqual({ USERNAME: EMAIL, PASSWORD: 'basket2026' });

    expect(account.email).toBe(EMAIL);
    expect(localStorage.getItem('customerSession')).toBe(TOKEN);
    expect(view.text()).toContain('My account');
    expect(view.text()).toContain('No orders yet');
    expect(calls.at(-1).headers.Authorization).toBe(`Bearer ${TOKEN}`);
  });

  it('signs in, and signs out again', async () => {
    const { view } = await open({ 'COGNITO InitiateAuth': { AuthenticationResult: { IdToken: TOKEN } } });
    await fill(view, { 'input[type="email"]': EMAIL, 'input[type="password"]': 'basket2026' });
    expect(view.text()).toContain(EMAIL);

    await button(view, 'Sign out').trigger('click');
    expect(account.token).toBeNull();
    expect(localStorage.getItem('customerSession')).toBeNull();
    expect(view.text()).toContain('Your account');
  });

  it('does not say whether the email or the password was wrong', async () => {
    const { view } = await open({ 'COGNITO InitiateAuth': cognitoError('NotAuthorizedException', 'Incorrect username or password.') });
    await fill(view, { 'input[type="email"]': EMAIL, 'input[type="password"]': 'wrong-one' });
    expect(view.find('.notice.error').text()).toBe('Incorrect email or password.');
    expect(account.token).toBeNull();
  });

  it('explains the password rules and an email that is already registered', async () => {
    const { view } = await open({ 'COGNITO SignUp': cognitoError('UsernameExistsException', 'User already exists') });
    await button(view, 'Create account').trigger('click');
    expect(view.text()).toContain('At least 8 characters, with a lower-case letter and a number.');
    await fill(view, { 'input[type="email"]': EMAIL, 'input[type="password"]': 'basket2026' });
    expect(view.find('.notice.error').text()).toBe('An account with this email already exists. Sign in instead.');
  });

  it('sends a new code when someone signs in before confirming their email', async () => {
    const { view, calls } = await open({
      'COGNITO InitiateAuth': cognitoError('UserNotConfirmedException', 'User is not confirmed.'),
      'COGNITO ResendConfirmationCode': {},
    });
    await fill(view, { 'input[type="email"]': EMAIL, 'input[type="password"]': 'basket2026' });
    expect(cognitoCall(calls, 'ResendConfirmationCode').body.Username).toBe(EMAIL);
    expect(view.text()).toContain("Your email address isn't confirmed yet");
    expect(view.find('input[autocomplete="one-time-code"]').exists()).toBe(true);
  });

  it('resets a forgotten password with an emailed code', async () => {
    const { view, calls } = await open({
      'COGNITO ForgotPassword': {},
      'COGNITO ConfirmForgotPassword': {},
      'COGNITO InitiateAuth': { AuthenticationResult: { IdToken: TOKEN } },
    });
    await button(view, 'Forgot your password?').trigger('click');
    await fill(view, { 'input[type="email"]': EMAIL });
    expect(cognitoCall(calls, 'ForgotPassword').body).toEqual({ ClientId: 'customer456', Username: EMAIL });

    await fill(view, { 'input[autocomplete="one-time-code"]': '654321', 'input[autocomplete="new-password"]': 'fresher2027' });
    expect(cognitoCall(calls, 'ConfirmForgotPassword').body).toEqual({
      ClientId: 'customer456',
      Username: EMAIL,
      ConfirmationCode: '654321',
      Password: 'fresher2027',
    });
    expect(account.email).toBe(EMAIL);
  });

  it('says that Google, Facebook and Apple sign-in are not available yet', async () => {
    const { view } = await open({});
    expect(view.text()).toContain('Sign-in with Google, Facebook or Apple is coming soon.');
    expect(() => signInWithProvider('Google')).toThrow('Sign-in with Google is not available yet.');
  });
});

describe('my orders', () => {
  const older = { ...order, id: 'GR-TQFD00-AAAA-BBBB', status: 'DELIVERED', paymentStatus: 'PAID' };

  it("lists the signed-in customer's orders and opens one in full", async () => {
    signedIn();
    const calls = fakeBackend({ 'GET /api/account/orders': { items: [order, older] } });
    const view = mount(AccountView);
    await flushPromises();

    expect(calls[0].headers.Authorization).toBe(`Bearer ${TOKEN}`);
    expect(view.findAll('[role="tab"]').map((t) => t.text())).toEqual(['Orders']);
    expect(view.text()).toContain('2 orders');
    const rows = view.findAll('.order-row');
    expect(rows.map((r) => r.find('.order-id').text())).toEqual([order.id, older.id]);
    expect(rows[1].find('.badge').text()).toBe('Delivered');

    await rows[0].trigger('click');
    expect(view.find('.order-details').text()).toContain('12 MG Road, Bengaluru'); // their own order: nothing masked
    expect(view.findAll('.steps li.done')).toHaveLength(1);
  });

  it('reports a problem without asking for a phone number again', async () => {
    signedIn();
    const reported = { ...older, issue: { status: 'OPEN', reason: 'MISSING_ITEM', note: 'no milk', createdAt: 'x' } };
    const calls = fakeBackend({
      'GET /api/account/orders': { items: [older] },
      [`POST /api/account/orders/${older.id}/issues`]: reported,
    });
    const view = mount(AccountView);
    await flushPromises();

    await button(view, 'Something wrong').trigger('click');
    expect(view.find('input[inputmode="numeric"]').exists()).toBe(false);
    await view.find('select').setValue('MISSING_ITEM');
    await view.find('textarea').setValue('no milk');
    await view.find('form').trigger('submit');
    await flushPromises();

    expect(calls.at(-1).body).toEqual({ reason: 'MISSING_ITEM', note: 'no milk' });
    expect(calls.at(-1).headers.Authorization).toBe(`Bearer ${TOKEN}`);
    expect(view.text()).toContain('Problem reported: An item was missing');
  });

  it('asks the customer to sign in again when their session has ended', async () => {
    signedIn();
    fakeBackend({ 'GET /api/account/orders': reply(401, { message: 'Unauthorized' }) });
    const view = mount(AccountView);
    await flushPromises();
    expect(account.token).toBeNull();
    expect(view.find('input[type="password"]').exists()).toBe(true);
  });
});

describe('ordering while signed in', () => {
  it("saves the order to the customer's account", async () => {
    signedIn();
    setQty('p-milk', 2);
    const calls = fakeBackend({
      'GET /api/products': { items: products },
      'POST /api/checkout/quote': quote,
      'POST /api/account/orders': reply(201, order),
    });
    const view = mount(CartView);
    await flushPromises();
    expect(view.text()).toContain(`Signed in as ${EMAIL}`);

    await view.find('input[autocomplete="postal-code"]').setValue('560001');
    await view.find('input[autocomplete="name"]').setValue('Asha Rao');
    await view.find('input[autocomplete="tel-national"]').setValue('9876543210');
    await view.find('textarea').setValue('12 MG Road, Bengaluru');
    await flushPromises();
    await button(view, 'Place order').trigger('click');
    await flushPromises();

    const sent = calls.find((c) => c.url === '/api/account/orders');
    expect(sent.headers.Authorization).toBe(`Bearer ${TOKEN}`);
    expect(calls.some((c) => c.url === '/api/orders')).toBe(false);
    expect(view.text()).toContain('This order is saved to your account');
    expect(view.find('a.btn').attributes('href')).toBe('#/account');
    expect(localStorage.getItem('lastOrder')).toBeNull(); // only guest orders are remembered for the Track page
  });
});

describe('the shop page', () => {
  it('has no link to, or mention of, the admin screens', async () => {
    fakeBackend({ 'GET /api/products': { items: products } });
    const page = mount(App);
    await flushPromises();
    expect(page.findAll('nav a').map((a) => a.text())).toEqual(['Shop', 'Track order', 'Sign in', 'Cart']);
    expect(page.html().toLowerCase()).not.toContain('admin');
  });

  it('shows My orders once the customer is signed in', async () => {
    signedIn();
    fakeBackend({ 'GET /api/products': { items: products } });
    const page = mount(App);
    await flushPromises();
    expect(page.findAll('nav a').map((a) => a.text())).toContain('My orders');
  });
});
