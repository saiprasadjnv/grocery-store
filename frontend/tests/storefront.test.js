import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { signOut } from '../src/services/customerAuth';
import { cart, clearCart, setQty } from '../src/stores/cart';
import { catalog } from '../src/stores/catalog';
import CartView from '../src/views/CartView.vue';
import ShopView from '../src/views/ShopView.vue';
import TrackView from '../src/views/TrackView.vue';
import { button, fakeBackend, order, products, quote, reply } from './helpers';

enableAutoUnmount(afterEach);

beforeEach(() => {
  signOut(); // these tests are a guest's view of the shop; tests/account.test.js covers signed-in customers
  localStorage.clear();
  clearCart();
  Object.assign(catalog, { items: [], loaded: false, loading: false, error: '' });
});

describe('shop', () => {
  it('lists products with prices in rupees and marks sold-out items', async () => {
    fakeBackend({ 'GET /api/products': { items: products } });
    const shop = mount(ShopView);
    await flushPromises();

    const cards = shop.findAll('article');
    expect(cards).toHaveLength(3);
    expect(cards[0].text()).toContain('Toned Milk');
    expect(cards[0].text()).toContain('₹28');
    expect(cards[2].text()).toContain('₹320.50');
    expect(cards[1].text()).toContain('Out of stock');
    expect(button(cards[1], 'Add')).toBeUndefined();
  });

  it('adds to the cart, never beyond what is in stock', async () => {
    fakeBackend({ 'GET /api/products': { items: products } });
    const shop = mount(ShopView);
    await flushPromises();

    const rice = shop.findAll('article')[2];
    await button(rice, 'Add').trigger('click');
    await rice.find('button[aria-label="Add one"]').trigger('click');
    expect(cart.lines['p-rice']).toBe(2);
    expect(rice.find('button[aria-label="Add one"]').attributes('disabled')).toBeDefined();
    expect(shop.find('.cart-bar').text()).toContain('2 items · ₹641');

    await rice.find('button[aria-label="Remove one"]').trigger('click');
    await rice.find('button[aria-label="Remove one"]').trigger('click');
    expect(cart.lines['p-rice']).toBeUndefined();
  });

  it('filters by search and by category', async () => {
    fakeBackend({ 'GET /api/products': { items: products } });
    const shop = mount(ShopView);
    await flushPromises();

    await shop.find('input[type="search"]').setValue('rice');
    expect(shop.findAll('article')).toHaveLength(1);
    await shop.find('input[type="search"]').setValue('');
    await button(shop.find('.chips'), 'Fruits').trigger('click');
    expect(shop.findAll('article').map((a) => a.find('h2').text())).toEqual(['Mango']);
  });

  it('offers a retry when the catalog cannot be loaded', async () => {
    fakeBackend({ 'GET /api/products': reply(503, { message: "We're busy right now." }) });
    const shop = mount(ShopView);
    await flushPromises();
    expect(shop.text()).toContain("We're busy right now.");
    expect(button(shop, 'Try again')).toBeDefined();
  });
});

describe('cart and checkout', () => {
  async function openCart(routes) {
    setQty('p-milk', 2);
    const calls = fakeBackend({ 'GET /api/products': { items: products }, ...routes });
    const view = mount(CartView);
    await flushPromises();
    return { view, calls };
  }

  async function fillDetails(view) {
    await view.find('input[autocomplete="postal-code"]').setValue('560001');
    await view.find('input[autocomplete="name"]').setValue('Asha Rao');
    await view.find('input[autocomplete="tel-national"]').setValue('9876543210');
    await view.find('textarea').setValue('12 MG Road, Bengaluru');
    await flushPromises();
  }

  it('asks the server for the price once a PIN code is entered', async () => {
    const { view, calls } = await openCart({ 'POST /api/checkout/quote': quote });
    expect(view.text()).toContain('Enter PIN code');

    await view.find('input[autocomplete="postal-code"]').setValue('560001');
    await flushPromises();

    const sent = calls.find((c) => c.url === '/api/checkout/quote');
    expect(sent.body).toEqual({ pin: '560001', items: [{ productId: 'p-milk', qty: 2 }] });
    expect(view.text()).toContain('We deliver to 560001');
    expect(view.find('.total').text()).toContain('₹86');
  });

  it('keeps Place order disabled until the details are valid, then places a guest COD order', async () => {
    const { view, calls } = await openCart({ 'POST /api/checkout/quote': quote, 'POST /api/orders': reply(201, order) });
    await view.find('input[autocomplete="postal-code"]').setValue('560001');
    await flushPromises();
    expect(button(view, 'Place order').attributes('disabled')).toBeDefined();

    await fillDetails(view);
    expect(button(view, 'Place order').attributes('disabled')).toBeUndefined();
    await button(view, 'Place order').trigger('click');
    await flushPromises();

    const call = calls.find((c) => c.method === 'POST' && c.url === '/api/orders');
    expect(call.headers).not.toHaveProperty('Authorization'); // a guest: no sign-in involved
    const sent = call.body;
    expect(sent.paymentMethod).toBe('COD');
    expect(sent.idempotencyKey).toMatch(/^[0-9a-f-]{36}$/);
    expect(sent.customer).toEqual({ name: 'Asha Rao', phone: '9876543210', address: '12 MG Road, Bengaluru', pin: '560001' });
    expect(sent.items).toEqual([{ productId: 'p-milk', qty: 2 }]);
    expect(sent).not.toHaveProperty('total'); // the browser never tells the server what to charge

    expect(view.text()).toContain('Order placed');
    expect(view.text()).toContain('GR-TQFE8X-BFZY-K7M2');
    expect(view.text()).toContain('₹86');
    expect(view.text()).toContain('Save this order ID');
    expect(view.text()).toContain('the only way to track this order');
    expect(cart.lines).toEqual({});
    expect(JSON.parse(localStorage.getItem('lastOrder'))).toEqual({ id: 'GR-TQFE8X-BFZY-K7M2' });
  });

  it('tells a guest they can sign in, and offers cash on delivery only for now', async () => {
    const { view } = await openCart({ 'POST /api/checkout/quote': quote });
    expect(view.text()).toContain("You're ordering as a guest");
    expect(view.find('a[href="#/account"]').text()).toContain('Sign in or create an account');

    const options = view.findAll('input[name="payment"]');
    expect(options.map((o) => o.attributes('value'))).toEqual(['COD', 'ONLINE']);
    expect(options[0].element.checked).toBe(true);
    expect(options[1].attributes('disabled')).toBeDefined(); // online payment is a placeholder
    expect(view.text()).toContain('UPI or card (coming soon)');
  });

  it('remembers delivery details as they are typed, so signing in midway loses nothing', async () => {
    const { view } = await openCart({ 'POST /api/checkout/quote': quote });
    await fillDetails(view);
    expect(JSON.parse(localStorage.getItem('customer'))).toEqual({ name: 'Asha Rao', phone: '9876543210', address: '12 MG Road, Bengaluru', pin: '560001' });
  });

  it('says so when the PIN code is not served', async () => {
    const { view } = await openCart({
      'POST /api/checkout/quote': { ...quote, pin: '110001', serviceable: false, ok: false, deliveryFee: 0, total: 5600 },
    });
    await view.find('input[autocomplete="postal-code"]').setValue('110001');
    await flushPromises();
    expect(view.text()).toContain("we don't deliver to 110001");
    expect(button(view, 'Place order').attributes('disabled')).toBeDefined();
  });

  it('shows stock problems and fixes the cart on request', async () => {
    const short = { ...quote, ok: false, problems: [{ productId: 'p-milk', available: 1, message: 'Only 1 left of Toned Milk.' }] };
    const { view } = await openCart({ 'POST /api/checkout/quote': short });
    await view.find('input[autocomplete="postal-code"]').setValue('560001');
    await flushPromises();
    expect(view.text()).toContain('Only 1 left of Toned Milk.');

    await button(view, 'Update my cart').trigger('click');
    expect(cart.lines['p-milk']).toBe(1);
  });

  it('shows the reason when the order is refused and keeps the cart', async () => {
    const { view } = await openCart({
      'POST /api/checkout/quote': quote,
      'POST /api/orders': reply(409, { message: 'Some items just sold out. Please review your cart.', problems: [] }),
    });
    await fillDetails(view);
    await button(view, 'Place order').trigger('click');
    await flushPromises();
    expect(view.text()).toContain('Some items just sold out');
    expect(cart.lines['p-milk']).toBe(2);
  });

  it('invites the customer to shop when the cart is empty', async () => {
    fakeBackend({ 'GET /api/products': { items: products } });
    const view = mount(CartView);
    await flushPromises();
    expect(view.text()).toContain('Your cart is empty');
  });
});

describe('order tracking', () => {
  // What tracking by order ID returns: progress and items, with the personal details masked.
  const dispatched = {
    ...order,
    customer: { name: 'Asha', phone: '••••••3210', pin: '560001' },
    status: 'DISPATCHED',
    courier: 'Porter',
    trackingRef: 'PT-123',
    history: [...order.history, { at: '2026-12-21T12:00:00.000Z', status: 'DISPATCHED', by: 'store' }],
  };

  async function track(routes) {
    const calls = fakeBackend(routes);
    const view = mount(TrackView);
    await view.find('input[placeholder="GR-XXXXXX-XXXX-XXXX"]').setValue(' gr-tqfe8x-bfzy-k7m2 ');
    await view.find('form').trigger('submit');
    await flushPromises();
    return { view, calls };
  }

  it('finds an order by its order ID alone and shows where it is', async () => {
    const { view, calls } = await track({ 'POST /api/orders/lookup': dispatched });
    expect(view.findAll('form input')).toHaveLength(1); // the order ID is all that is asked for
    expect(calls[0].body).toEqual({ orderId: 'GR-TQFE8X-BFZY-K7M2' });
    expect(view.text()).toContain('Delivering to Asha, PIN code 560001');
    expect(view.find('.badge').text()).toBe('Out for delivery');
    expect(view.findAll('.steps li.done')).toHaveLength(4);
    expect(view.text()).toContain('Porter');
    expect(view.text()).toContain('PT-123');
    expect(view.text()).toContain('To pay on delivery');
  });

  it('says so when nothing matches', async () => {
    const { view } = await track({
      'POST /api/orders/lookup': reply(404, { message: "We couldn't find an order with that ID. Check it and try again." }),
    });
    expect(view.text()).toContain("We couldn't find an order");
    expect(view.find('.panel').exists()).toBe(false);
  });

  it('opens the last guest order placed in this browser without retyping its ID', async () => {
    localStorage.setItem('lastOrder', JSON.stringify({ id: 'GR-TQFE8X-BFZY-K7M2' }));
    const calls = fakeBackend({ 'POST /api/orders/lookup': dispatched });
    const view = mount(TrackView);
    await flushPromises();
    expect(calls[0].body).toEqual({ orderId: 'GR-TQFE8X-BFZY-K7M2' });
    expect(view.find('.badge').text()).toBe('Out for delivery');
  });

  it('lets a guest report a problem once, proving the order is theirs with its phone number', async () => {
    const reported = { ...dispatched, issue: { status: 'OPEN', reason: 'DAMAGED', note: 'leaking', createdAt: 'x' } };
    const { view, calls } = await track({
      'POST /api/orders/lookup': dispatched,
      'POST /api/orders/GR-TQFE8X-BFZY-K7M2/issues': reported,
    });
    await button(view, 'Something wrong').trigger('click');
    await view.find('select').setValue('DAMAGED');
    await view.find('textarea').setValue('leaking');
    await view.find('input[inputmode="numeric"]').setValue('9876543210');
    await button(view, 'Report problem').element.form.dispatchEvent(new Event('submit'));
    await flushPromises();

    expect(calls.at(-1).body).toEqual({ phone: '9876543210', reason: 'DAMAGED', note: 'leaking' });
    expect(view.text()).toContain('Problem reported: An item was damaged');
    expect(button(view, 'Something wrong')).toBeUndefined();
  });

  it('shows a cancelled order as cancelled', async () => {
    const { view } = await track({ 'POST /api/orders/lookup': { ...order, status: 'CANCELLED', paymentStatus: 'VOID' } });
    expect(view.text()).toContain('This order was cancelled');
    expect(view.find('.steps').exists()).toBe(false);
  });
});
