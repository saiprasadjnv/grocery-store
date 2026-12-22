import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import AdminProducts from '../src/components/admin/AdminProducts.vue';
import { session } from '../src/services/adminAuth';
import { clearCart } from '../src/stores/cart';
import { catalog } from '../src/stores/catalog';
import { preparePicture } from '../src/utils/picture';
import ShopView from '../src/views/ShopView.vue';
import { button, fakeBackend, products, reply } from './helpers';

// Shrinking a picture needs a real browser's canvas; here it just names the file it was given.
vi.mock('../src/utils/picture', () => ({ preparePicture: vi.fn(async (file) => `prepared:${file.name}`) }));

const BASE = 'https://pictures.example/pictures';
const TOKEN = 'test-token';
const [plainMilk, mango, plainRice] = products;
const milk = { ...plainMilk, pictures: ['p-milk-b.jpg', 'p-milk-a.jpg', 'p-milk-c.jpg'] }; // the admin's order, not alphabetical
const rice = { ...plainRice, pictures: ['p-rice-1.jpg'] };

enableAutoUnmount(afterEach);

beforeEach(() => {
  localStorage.clear();
  clearCart();
  Object.assign(catalog, { items: [], pictureBase: '', loaded: false, loading: false, error: '' });
  session.token = TOKEN;
  session.email = 'owner@example.com';
  window.scrollTo = vi.fn();
  window.confirm = vi.fn(() => true);
  preparePicture.mockClear();
});

describe('pictures in the shop', () => {
  async function openShop() {
    fakeBackend({ 'GET /api/products': { items: [milk, mango, rice], pictureBase: BASE } });
    const shop = mount(ShopView);
    await flushPromises();
    return shop;
  }
  const count = (gallery) => gallery.find('.gallery-count').text();

  it('shows a product’s pictures in the order the admin chose, and the arrows step through them', async () => {
    const shop = await openShop();
    const gallery = shop.findAll('article')[0].find('.gallery');

    expect(gallery.findAll('img').map((img) => img.attributes('src'))).toEqual([
      `${BASE}/p-milk-b.jpg`,
      `${BASE}/p-milk-a.jpg`,
      `${BASE}/p-milk-c.jpg`,
    ]);
    expect(gallery.find('img').attributes('alt')).toBe('Toned Milk, picture 1 of 3');
    expect(count(gallery)).toBe('1 / 3');

    const previous = gallery.find('button[aria-label="Previous picture"]');
    const next = gallery.find('button[aria-label="Next picture"]');
    expect(previous.attributes('disabled')).toBeDefined(); // nothing before the first
    await next.trigger('click');
    expect(count(gallery)).toBe('2 / 3');
    await next.trigger('click');
    expect(count(gallery)).toBe('3 / 3');
    expect(next.attributes('disabled')).toBeDefined(); // nothing after the last
    await previous.trigger('click');
    expect(count(gallery)).toBe('2 / 3');
  });

  it('follows the shopper’s swipe and the arrow keys', async () => {
    const shop = await openShop();
    const gallery = shop.findAll('article')[0].find('.gallery');
    const strip = gallery.find('.gallery-strip');

    // A swipe scrolls the strip two pictures along.
    Object.defineProperty(strip.element, 'clientWidth', { value: 200, configurable: true });
    Object.defineProperty(strip.element, 'scrollLeft', { value: 400, configurable: true });
    await strip.trigger('scroll');
    expect(count(gallery)).toBe('3 / 3');

    await strip.trigger('keydown', { key: 'ArrowLeft' });
    expect(count(gallery)).toBe('2 / 3');
  });

  it('shows a single picture without arrows, and the emoji when a product has no pictures', async () => {
    const shop = await openShop();
    const [, mangoCard, riceCard] = shop.findAll('article');

    expect(riceCard.findAll('.gallery img')).toHaveLength(1);
    expect(riceCard.find('.gallery img').attributes('alt')).toBe('Sona Masoori Rice');
    expect(riceCard.find('.gallery-nav').exists()).toBe(false);
    expect(riceCard.find('.gallery-count').exists()).toBe(false);

    expect(mangoCard.find('.gallery').exists()).toBe(false);
    expect(mangoCard.find('.thumb').text()).toBe('🥭');
  });

  it('opens the pictures larger where the shopper tapped, and closes again', async () => {
    const shop = await openShop();
    expect(shop.find('.viewer').exists()).toBe(false);

    await shop.findAll('article')[0].findAll('.gallery img')[1].trigger('click');
    await flushPromises();
    const viewer = shop.find('.viewer');
    expect(viewer.attributes('role')).toBe('dialog');
    expect(viewer.attributes('aria-label')).toBe('Pictures of Toned Milk');
    expect(count(viewer)).toBe('2 / 3'); // starts at the picture that was tapped
    expect(viewer.findAll('img')).toHaveLength(3);
    expect(viewer.text()).toContain('₹28');

    await viewer.find('button[aria-label="Close pictures"]').trigger('click');
    expect(shop.find('.viewer').exists()).toBe(false);

    await shop.findAll('article')[0].find('.gallery img').trigger('click');
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await flushPromises();
    expect(shop.find('.viewer').exists()).toBe(false);
  });
});

describe('pictures in the admin page', () => {
  const PICTURES = '/api/admin/products/p-milk/pictures';

  /** Opens the admin product list and the edit form of the first product. */
  async function editMilk(product, routes = {}) {
    const calls = fakeBackend({
      'GET /api/admin/products': { items: [product, mango, plainRice], pictureBase: BASE },
      'GET /api/products': { items: [product, mango, plainRice], pictureBase: BASE },
      ...routes,
    });
    const view = mount(AdminProducts);
    await flushPromises();
    await button(view.findAll('tbody tr')[0], 'Edit').trigger('click');
    return { view, calls, panel: view.find('.pictures') };
  }

  async function choose(panel, ...names) {
    const chooser = panel.find('input[type="file"]');
    Object.defineProperty(chooser.element, 'files', { value: names.map((name) => new File(['x'], name)), configurable: true });
    await chooser.trigger('change');
    await flushPromises();
  }

  const shown = (panel) => panel.findAll('.picture-list img').map((img) => img.attributes('src').replace(`${BASE}/`, ''));
  const sent = (calls, method) => calls.filter((c) => c.method === method && c.url === PICTURES);

  it('uploads pictures one after another, each added after the ones already there', async () => {
    let pictures = ['p-milk-b.jpg'];
    const { view, calls, panel } = await editMilk({ ...plainMilk, pictures }, {
      [`POST ${PICTURES}`]: () => {
        pictures = [...pictures, `p-milk-new${pictures.length}.jpg`];
        return reply(201, { ...plainMilk, pictures });
      },
    });
    expect(panel.find('h2').text()).toBe('Pictures of Toned Milk');
    expect(shown(panel)).toEqual(['p-milk-b.jpg']);

    await choose(panel, 'front.png', 'back.heic');

    const uploads = sent(calls, 'POST');
    expect(uploads.map((c) => c.body)).toEqual([{ data: 'prepared:front.png' }, { data: 'prepared:back.heic' }]);
    expect(uploads[0].headers.Authorization).toBe(`Bearer ${TOKEN}`);
    expect(shown(panel)).toEqual(['p-milk-b.jpg', 'p-milk-new1.jpg', 'p-milk-new2.jpg']);
    expect(view.findAll('tbody tr')[0].text()).toContain('3 pictures'); // the list behind the form is up to date too
  });

  it('moves a picture earlier or later and saves the new order straight away', async () => {
    const { calls, panel } = await editMilk(milk, {
      [`PUT ${PICTURES}`]: (body) => ({ ...milk, pictures: body.pictures }),
    });
    expect(panel.findAll('.picture-list li')[0].text()).toContain('shown first');
    expect(panel.find('button[aria-label="Move picture 1 earlier"]').attributes('disabled')).toBeDefined();
    expect(panel.find('button[aria-label="Move picture 3 later"]').attributes('disabled')).toBeDefined();

    await panel.find('button[aria-label="Move picture 3 earlier"]').trigger('click');
    await flushPromises();
    expect(sent(calls, 'PUT')[0].body).toEqual({ pictures: ['p-milk-b.jpg', 'p-milk-c.jpg', 'p-milk-a.jpg'] });
    expect(shown(panel)).toEqual(['p-milk-b.jpg', 'p-milk-c.jpg', 'p-milk-a.jpg']);

    await panel.find('button[aria-label="Move picture 1 later"]').trigger('click');
    await flushPromises();
    expect(sent(calls, 'PUT')[1].body).toEqual({ pictures: ['p-milk-c.jpg', 'p-milk-b.jpg', 'p-milk-a.jpg'] });
    expect(panel.findAll('.picture-list li')[0].find('img').attributes('src')).toBe(`${BASE}/p-milk-c.jpg`);
  });

  it('removes a picture only after confirmation', async () => {
    const { calls, panel } = await editMilk(milk, {
      [`PUT ${PICTURES}`]: (body) => ({ ...milk, pictures: body.pictures }),
    });
    window.confirm = vi.fn(() => false);
    await panel.find('button[aria-label="Remove picture 2"]').trigger('click');
    expect(sent(calls, 'PUT')).toHaveLength(0);

    window.confirm = vi.fn(() => true);
    await panel.find('button[aria-label="Remove picture 2"]').trigger('click');
    await flushPromises();
    expect(sent(calls, 'PUT')[0].body).toEqual({ pictures: ['p-milk-b.jpg', 'p-milk-c.jpg'] });
    expect(shown(panel)).toEqual(['p-milk-b.jpg', 'p-milk-c.jpg']);
  });

  it('shows why the server refused a picture and keeps the ones already there', async () => {
    const { panel } = await editMilk(milk, {
      [`POST ${PICTURES}`]: reply(400, { message: 'Only JPEG, PNG and WebP pictures can be uploaded.' }),
    });
    await choose(panel, 'notes.txt');
    expect(panel.find('.notice.error').text()).toBe('Only JPEG, PNG and WebP pictures can be uploaded.');
    expect(shown(panel)).toHaveLength(3);
  });

  it('reloads when someone else changed the pictures meanwhile', async () => {
    const { calls, panel } = await editMilk(milk, {
      [`PUT ${PICTURES}`]: reply(409, { message: 'The pictures changed while you were arranging them. Reload and try again.' }),
    });
    await panel.find('button[aria-label="Move picture 2 earlier"]').trigger('click');
    await flushPromises();
    expect(panel.text()).toContain('The pictures changed while you were arranging them');
    expect(calls.filter((c) => c.key === 'GET /api/admin/products')).toHaveLength(2);
  });

  it('stops at eight pictures', async () => {
    const seven = { ...plainMilk, pictures: Array.from({ length: 7 }, (_, i) => `p-milk-${i}.jpg`) };
    const { calls, panel } = await editMilk(seven, {
      [`POST ${PICTURES}`]: reply(201, { ...plainMilk, pictures: [...seven.pictures, 'p-milk-7.jpg'] }),
    });
    await choose(panel, 'one.jpg', 'two.jpg', 'three.jpg');

    expect(sent(calls, 'POST')).toHaveLength(1); // only one more fits
    expect(panel.find('.notice.error').text()).toContain('only the first 1 of those 3 was added');
    expect(button(panel, 'Add pictures').attributes('disabled')).toBeDefined();
    expect(panel.text()).toContain("That's the most a product can have.");
  });

  it('keeps a new product open after saving, so its pictures can be added', async () => {
    const created = { ...plainRice, id: 'p-new12345', title: 'Jaggery', pictures: undefined };
    const calls = fakeBackend({
      'GET /api/admin/products': { items: [], pictureBase: BASE },
      'GET /api/products': { items: [], pictureBase: BASE },
      'POST /api/admin/products': reply(201, created),
      'POST /api/admin/products/p-new12345/pictures': reply(201, { ...created, pictures: ['p-new12345-a.jpg'] }),
    });
    const view = mount(AdminProducts);
    await flushPromises();
    await button(view, 'Add product').trigger('click');
    expect(view.find('.pictures').exists()).toBe(false);
    expect(view.text()).toContain('Save the product first');

    await view.find('form').trigger('submit');
    await flushPromises();
    expect(view.text()).toContain('Product added. You can add its pictures below.');
    const panel = view.find('.pictures');
    expect(panel.find('h2').text()).toBe('Pictures of Jaggery');
    expect(panel.text()).toContain('No pictures yet');

    await choose(panel, 'jaggery.jpg');
    expect(calls.at(-2).url).toBe('/api/admin/products/p-new12345/pictures');
    expect(shown(panel)).toEqual(['p-new12345-a.jpg']);
  });
});
