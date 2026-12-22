import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import AdminAreas from '../src/components/admin/AdminAreas.vue';
import AdminAudit from '../src/components/admin/AdminAudit.vue';
import AdminOrders from '../src/components/admin/AdminOrders.vue';
import AdminProducts from '../src/components/admin/AdminProducts.vue';
import AdminApp from '../src/AdminApp.vue';
import { session, signOut } from '../src/services/adminAuth';
import AdminView from '../src/views/AdminView.vue';
import { button, cognitoError, fakeBackend, order, products, reply } from './helpers';

const TOKEN = 'test-token';

enableAutoUnmount(afterEach);

beforeEach(() => {
  session.token = TOKEN;
  session.email = 'owner@example.com';
  window.scrollTo = vi.fn();
  window.confirm = vi.fn(() => true);
});

describe('admin sign-in', () => {
  it('shows the sign-in form when signed out and the dashboard when signed in', async () => {
    fakeBackend({ 'GET /api/admin/orders': { items: [] } });
    signOut();
    const view = mount(AdminView);
    expect(view.text()).toContain('Admin sign-in');
    expect(view.find('input[type="password"]').exists()).toBe(true);

    session.token = TOKEN;
    session.email = 'owner@example.com';
    await flushPromises();
    expect(view.text()).toContain('Store admin');
    expect(view.text()).toContain('owner@example.com');
    expect(view.findAll('[role="tab"]').map((t) => t.text())).toEqual(['Orders', 'Products & stock', 'Delivery areas', 'Activity log']);
  });

  it('is its own page, with a way back to the shop', async () => {
    signOut();
    const page = mount(AdminApp);
    expect(page.find('.brand').attributes('href')).toBe('/admin');
    expect(page.find('nav a').attributes('href')).toBe('/');
    expect(page.find('nav a').text()).toBe('View the shop');
    expect(page.text()).toContain('Admin sign-in');
  });

  it('signs in with the admin app client, never the customers one', async () => {
    signOut();
    const calls = fakeBackend({ 'COGNITO InitiateAuth': cognitoError('NotAuthorizedException', 'Incorrect username or password.') });
    const view = mount(AdminView);
    await view.find('input[type="email"]').setValue('owner@example.com');
    await view.find('input[type="password"]').setValue('not-the-password');
    await view.find('form').trigger('submit');
    await flushPromises();
    expect(calls.find((c) => c.key === 'COGNITO InitiateAuth').body.ClientId).toBe('admin123');
    expect(view.text()).toContain('Incorrect username or password.');
    expect(session.token).toBeNull();
  });

  it('signs the admin out when the server says the session has ended', async () => {
    fakeBackend({ 'GET /api/admin/orders': reply(401, { message: 'Unauthorized' }) });
    const orders = mount(AdminOrders);
    await flushPromises();
    expect(session.token).toBeNull();
    expect(orders.text()).toContain('Please sign in again');
  });
});

describe('admin orders', () => {
  const packed = { ...order, id: 'GR-PACKED-0001', status: 'PACKED' };
  const complained = {
    ...order,
    id: 'GR-ISSUE-0001',
    status: 'DELIVERED',
    paymentStatus: 'PAID',
    issue: { status: 'OPEN', reason: 'EXPIRED', note: 'past its date', createdAt: 'x' },
  };

  it('sends the admin token and moves an order to the next step', async () => {
    const calls = fakeBackend({
      'GET /api/admin/orders': { items: [order] },
      'PATCH /api/admin/orders/GR-TQFE8X-BFZY-K7M2/status': { ...order, status: 'ACCEPTED' },
    });
    const view = mount(AdminOrders);
    await flushPromises();
    expect(calls[0].headers.Authorization).toBe(`Bearer ${TOKEN}`);
    expect(view.text()).toContain('Asha Rao');
    expect(view.text()).toContain('2 × Toned Milk');
    expect(view.text()).toContain('Guest order');

    await button(view, 'Accept order').trigger('click');
    await flushPromises();
    expect(calls.at(-1).body).toEqual({ status: 'ACCEPTED' });
    expect(view.find('.badge').text()).toBe('Accepted');
    expect(button(view, 'Mark as packed')).toBeDefined();
  });

  it('shows which account placed an order', async () => {
    fakeBackend({ 'GET /api/admin/orders': { items: [{ ...order, accountId: 'account-1', accountEmail: 'asha@example.com' }] } });
    const view = mount(AdminOrders);
    await flushPromises();
    expect(view.text()).toContain('Account: asha@example.com');
    expect(view.text()).not.toContain('Guest order');
  });

  it('asks for courier details before dispatching', async () => {
    const calls = fakeBackend({
      'GET /api/admin/orders': { items: [packed] },
      'PATCH /api/admin/orders/GR-PACKED-0001/status': { ...packed, status: 'DISPATCHED', courier: 'Porter', trackingRef: 'PT-9' },
    });
    const view = mount(AdminOrders);
    await flushPromises();

    await button(view, 'Book courier').trigger('click');
    expect(calls).toHaveLength(1); // nothing sent yet
    await view.find('input[placeholder="e.g. Dunzo, Porter"]').setValue('Porter');
    await view.findAll('form.inline input')[1].setValue('PT-9');
    await view.find('form.inline').trigger('submit');
    await flushPromises();

    expect(calls.at(-1).body).toEqual({ status: 'DISPATCHED', courier: 'Porter', trackingRef: 'PT-9' });
    expect(view.text()).toContain('Courier: Porter · PT-9');
  });

  it('cancels only after confirmation', async () => {
    const calls = fakeBackend({
      'GET /api/admin/orders': { items: [order] },
      'PATCH /api/admin/orders/GR-TQFE8X-BFZY-K7M2/status': { ...order, status: 'CANCELLED' },
    });
    const view = mount(AdminOrders);
    await flushPromises();

    window.confirm = vi.fn(() => false);
    await button(view, 'Cancel order').trigger('click');
    expect(calls).toHaveLength(1);

    window.confirm = vi.fn(() => true);
    await button(view, 'Cancel order').trigger('click');
    await flushPromises();
    expect(window.confirm.mock.calls[0][0]).toContain('Stock will be put back');
    expect(calls.at(-1).body).toEqual({ status: 'CANCELLED' });
  });

  it('shows an error and reloads when another admin got there first', async () => {
    const calls = fakeBackend({
      'GET /api/admin/orders': { items: [order] },
      'PATCH /api/admin/orders/GR-TQFE8X-BFZY-K7M2/status': reply(409, { message: 'This order was just changed by someone else. Reload and try again.' }),
    });
    const view = mount(AdminOrders);
    await flushPromises();
    await button(view, 'Accept order').trigger('click');
    await flushPromises();
    expect(view.text()).toContain('just changed by someone else');
    expect(calls.filter((c) => c.method === 'GET')).toHaveLength(2);
  });

  it('lists customer problems and records the decision', async () => {
    const resolved = { ...complained, issue: { ...complained.issue, status: 'RESOLVED', decision: 'REPLACEMENT', resolvedBy: 'owner@example.com', resolvedAt: 'x' } };
    const calls = fakeBackend({
      'GET /api/admin/orders': { items: [order, complained] },
      'PATCH /api/admin/orders/GR-ISSUE-0001/issue': resolved,
    });
    const view = mount(AdminOrders);
    await flushPromises();
    expect(view.findAll('article')).toHaveLength(1); // "To do" hides delivered orders

    await button(view, 'Problems').trigger('click');
    expect(view.findAll('article')).toHaveLength(1);
    expect(view.text()).toContain('An item was expired');
    expect(view.text()).toContain('past its date');

    await view.find('select').setValue('REPLACEMENT');
    await view.find('form.inline').trigger('submit');
    await flushPromises();
    expect(calls.at(-1).body).toEqual({ decision: 'REPLACEMENT', note: '', refundRef: '' });
  });
});

describe('admin products', () => {
  it('edits a product, converting rupees to paise', async () => {
    const calls = fakeBackend({
      'GET /api/admin/products': { items: products },
      'GET /api/products': { items: products },
      'PUT /api/admin/products/p-rice': products[2],
    });
    const view = mount(AdminProducts);
    await flushPromises();
    expect(view.findAll('tbody tr')).toHaveLength(3);
    expect(view.find('.low').text()).toBe('0'); // low stock is highlighted

    await button(view.findAll('tbody tr')[2], 'Edit').trigger('click');
    const price = view.find('input[step="0.01"]');
    expect(price.element.value).toBe('320.5');
    await price.setValue('335.75');
    await view.find('input[step="1"]').setValue('12');
    await view.find('form').trigger('submit');
    await flushPromises();

    const sent = calls.find((c) => c.method === 'PUT');
    expect(sent.url).toBe('/api/admin/products/p-rice');
    expect(sent.body).toMatchObject({ title: 'Sona Masoori Rice', price: 33575, stock: 12, active: true });
    expect(view.find('form').exists()).toBe(false);
  });

  it('adjusts stock by a difference, so orders placed meanwhile are not overwritten', async () => {
    const calls = fakeBackend({
      'GET /api/admin/products': { items: products },
      'GET /api/products': { items: products },
      'POST /api/admin/products/p-rice/stock': { ...products[2], stock: 22 },
    });
    const view = mount(AdminProducts);
    await flushPromises();

    await button(view.findAll('tbody tr')[2], 'Adjust stock').trigger('click');
    expect(view.find('form h2').text()).toContain('Sona Masoori Rice (2 in stock)');
    await view.find('form input[type="number"]').setValue('20');
    await view.findAll('form input')[1].setValue('Delivery received');
    await view.find('form').trigger('submit');
    await flushPromises();

    const sent = calls.find((c) => c.method === 'POST');
    expect(sent.headers.Authorization).toBe(`Bearer ${TOKEN}`);
    expect(sent.body).toEqual({ change: 20, reason: 'Delivery received' });
    expect(view.find('form').exists()).toBe(false);
    expect(view.findAll('tbody tr')[2].text()).toContain('22');
  });

  it('refuses to take off more stock than there is, and shows the current number', async () => {
    const calls = fakeBackend({
      'GET /api/admin/products': { items: products },
      'POST /api/admin/products/p-rice/stock': reply(409, { message: "Stock is 2 now, so it can't be changed by -5." }),
    });
    const view = mount(AdminProducts);
    await flushPromises();
    await button(view.findAll('tbody tr')[2], 'Adjust stock').trigger('click');
    await view.find('form input[type="number"]').setValue('-5');
    await view.find('form').trigger('submit');
    await flushPromises();

    expect(calls.find((c) => c.method === 'POST').body).toEqual({ change: -5, reason: '' });
    expect(view.text()).toContain("Stock is 2 now, so it can't be changed by -5.");
    expect(view.find('form').exists()).toBe(true);
    expect(calls.filter((c) => c.key === 'GET /api/admin/products')).toHaveLength(2); // reloaded to show the latest stock
  });

  it('adds a product and reports a refusal from the server', async () => {
    const calls = fakeBackend({
      'GET /api/admin/products': { items: [] },
      'POST /api/admin/products': reply(400, { message: "'unit' is required (1-20 characters)." }),
    });
    const view = mount(AdminProducts);
    await flushPromises();
    await button(view, 'Add product').trigger('click');
    await view.find('form').trigger('submit');
    await flushPromises();
    expect(calls.at(-1).method).toBe('POST');
    expect(view.text()).toContain("'unit' is required");
    expect(view.find('form').exists()).toBe(true); // the form stays open to fix it
  });
});

describe('admin delivery areas and activity log', () => {
  const area = { id: '560001', deliveryFee: 3000, eta: 'Same day, 4-8 pm', active: true };

  it('saves, pauses and removes delivery areas', async () => {
    const calls = fakeBackend({
      'GET /api/admin/pins': { items: [area] },
      'PUT /api/admin/pins/560034': {},
      'PUT /api/admin/pins/560001': {},
      'DELETE /api/admin/pins/560001': {},
    });
    const view = mount(AdminAreas);
    await flushPromises();
    expect(view.text()).toContain('₹30');

    const inputs = view.findAll('form input');
    await inputs[0].setValue('560034');
    await inputs[1].setValue('45');
    await inputs[2].setValue('Next day');
    await view.find('form').trigger('submit');
    await flushPromises();
    expect(calls.find((c) => c.url === '/api/admin/pins/560034').body).toEqual({ deliveryFee: 4500, eta: 'Next day', active: true });

    await button(view, 'Pause').trigger('click');
    await flushPromises();
    expect(calls.findLast((c) => c.method === 'PUT').body).toEqual({ deliveryFee: 3000, eta: 'Same day, 4-8 pm', active: false });

    await button(view, 'Remove').trigger('click');
    await flushPromises();
    expect(calls.some((c) => c.method === 'DELETE' && c.url === '/api/admin/pins/560001')).toBe(true);
  });

  it('shows who changed what', async () => {
    fakeBackend({
      'GET /api/admin/audit': {
        items: [{ id: 'a1', at: '2026-12-21T10:00:00.000Z', actor: 'owner@example.com', action: 'PRODUCT_UPDATED', target: 'p-rice', detail: 'Rice: stock 2 → 12' }],
      },
    });
    const view = mount(AdminAudit);
    await flushPromises();
    const row = view.find('tbody tr').text();
    expect(row).toContain('owner@example.com');
    expect(row).toContain('Product changed');
    expect(row).toContain('stock 2 → 12');
  });
});
