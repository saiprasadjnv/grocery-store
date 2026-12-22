<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { api } from '../services/api';
import { cart, clearCart, setQty } from '../stores/cart';
import { catalog, loadCatalog } from '../stores/catalog';
import { rupees } from '../utils/format';
import QtyStepper from '../components/QtyStepper.vue';

function savedCustomer() {
  try {
    return JSON.parse(localStorage.getItem('customer')) || {};
  } catch {
    return {};
  }
}
const form = reactive({ name: '', phone: '', address: '', pin: '', ...savedCustomer() });

const lines = computed(() =>
  Object.entries(cart.lines).map(([id, qty]) => ({ id, qty, product: catalog.items.find((p) => p.id === id) })),
);
const items = computed(() => Object.entries(cart.lines).map(([productId, qty]) => ({ productId, qty })));
const subtotal = computed(() => lines.value.reduce((sum, l) => sum + (l.product ? l.product.price * l.qty : 0), 0));

// The server works out prices, delivery fee and stock. What the browser shows before that is only a preview.
const quote = ref(null);
const quoting = ref(false);
const quoteError = ref('');
const pinValid = computed(() => /^[1-9]\d{5}$/.test(form.pin));
let latestQuote = 0;

async function refreshQuote() {
  const mine = ++latestQuote;
  quoteError.value = '';
  if (!pinValid.value || !items.value.length) {
    quote.value = null;
    return;
  }
  quoting.value = true;
  try {
    const result = await api('/checkout/quote', { method: 'POST', body: { pin: form.pin, items: items.value } });
    if (mine === latestQuote) quote.value = result;
  } catch (e) {
    if (mine === latestQuote) {
      quote.value = null;
      quoteError.value = e.message;
    }
  } finally {
    if (mine === latestQuote) quoting.value = false;
  }
}

// One key per version of the cart: a retry or double tap sends the same key, so it can't create a second order.
let idempotencyKey = crypto.randomUUID();
watch(
  () => [form.pin, JSON.stringify(cart.lines)],
  () => {
    idempotencyKey = crypto.randomUUID();
    refreshQuote();
  },
);
onMounted(() => {
  loadCatalog();
  refreshQuote();
});

function fixCart() {
  for (const problem of quote.value?.problems || []) setQty(problem.productId, problem.available);
}

const detailsValid = computed(
  () => form.name.trim().length >= 2 && /^[6-9]\d{9}$/.test(form.phone) && form.address.trim().length >= 10,
);
const placing = ref(false);
const orderError = ref('');
const placed = ref(null);

async function placeOrder() {
  if (placing.value) return;
  placing.value = true;
  orderError.value = '';
  try {
    const order = await api('/orders', {
      method: 'POST',
      body: {
        idempotencyKey,
        paymentMethod: 'COD',
        customer: { name: form.name, phone: form.phone, address: form.address, pin: form.pin },
        items: items.value,
      },
    });
    localStorage.setItem('customer', JSON.stringify(form));
    localStorage.setItem('lastOrder', JSON.stringify({ id: order.id, phone: form.phone }));
    placed.value = order;
    clearCart();
    loadCatalog(true);
  } catch (e) {
    orderError.value = e.message;
    if (e.status === 409) {
      await loadCatalog(true);
      await refreshQuote();
    }
  } finally {
    placing.value = false;
  }
}
</script>

<template>
  <section v-if="placed" class="panel center">
    <div class="big-emoji" aria-hidden="true">✅</div>
    <h1>Order placed</h1>
    <p>
      Your order ID is <strong class="order-id">{{ placed.id }}</strong>
    </p>
    <p>
      Please keep <strong>{{ rupees(placed.total) }}</strong> ready to pay on delivery.
      <span v-if="placed.eta">Expected: {{ placed.eta }}.</span>
    </p>
    <p class="actions">
      <a class="btn" href="#/track">Track this order</a>
      <a class="btn ghost" href="#/">Keep shopping</a>
    </p>
  </section>

  <section v-else-if="!lines.length" class="panel center">
    <div class="big-emoji" aria-hidden="true">🧺</div>
    <h1>Your cart is empty</h1>
    <p><a class="btn" href="#/">Browse products</a></p>
  </section>

  <section v-else class="checkout">
    <div>
      <h1>Your cart</h1>
      <ul class="lines">
        <li v-for="l in lines" :key="l.id">
          <span class="line-emoji" aria-hidden="true">{{ l.product?.emoji || '🛒' }}</span>
          <div class="line-main">
            <strong>{{ l.product?.title || 'Item no longer available' }}</strong>
            <span class="muted" v-if="l.product">{{ l.product.unit }} · {{ rupees(l.product.price) }}</span>
          </div>
          <QtyStepper :qty="l.qty" :max="l.product?.stock ?? 0" @change="(q) => setQty(l.id, q, l.product?.stock ?? 0)" />
          <strong class="line-total">{{ rupees((l.product?.price || 0) * l.qty) }}</strong>
        </li>
      </ul>

      <div v-if="quote?.problems?.length" class="notice error">
        <p v-for="p in quote.problems" :key="p.productId">{{ p.message }}</p>
        <button type="button" class="btn small" @click="fixCart">Update my cart</button>
      </div>

      <h2>Delivery details</h2>
      <form class="form" @submit.prevent="placeOrder">
        <label>
          PIN code
          <input v-model.trim="form.pin" inputmode="numeric" maxlength="6" placeholder="6-digit PIN code" autocomplete="postal-code" required />
        </label>
        <p v-if="quoting" class="muted">Checking delivery…</p>
        <p v-else-if="quoteError" class="notice error">{{ quoteError }}</p>
        <p v-else-if="quote && !quote.serviceable" class="notice error">Sorry, we don't deliver to {{ quote.pin }} yet.</p>
        <p v-else-if="quote" class="notice ok">
          We deliver to {{ quote.pin }}. {{ quote.eta }} · Delivery fee {{ rupees(quote.deliveryFee) }}
        </p>

        <label>
          Full name
          <input v-model.trim="form.name" maxlength="60" autocomplete="name" required />
        </label>
        <label>
          Mobile number
          <input v-model.trim="form.phone" inputmode="numeric" maxlength="10" placeholder="10-digit mobile number" autocomplete="tel-national" required />
        </label>
        <label>
          Delivery address
          <textarea v-model.trim="form.address" rows="3" maxlength="300" placeholder="House / flat, street, landmark" autocomplete="street-address" required></textarea>
        </label>
      </form>
    </div>

    <aside class="summary panel">
      <h2>Order summary</h2>
      <dl>
        <div><dt>Items</dt><dd>{{ rupees(quote ? quote.subtotal : subtotal) }}</dd></div>
        <div><dt>Delivery</dt><dd>{{ quote?.serviceable ? rupees(quote.deliveryFee) : 'Enter PIN code' }}</dd></div>
        <div class="total"><dt>To pay</dt><dd>{{ rupees(quote?.serviceable ? quote.total : subtotal) }}</dd></div>
      </dl>
      <p class="pay-method">💵 Cash on delivery</p>
      <p v-if="orderError" class="notice error">{{ orderError }}</p>
      <button type="button" class="btn block" :disabled="!quote?.ok || !detailsValid || placing" @click="placeOrder">
        {{ placing ? 'Placing order…' : 'Place order' }}
      </button>
      <p v-if="quote?.ok && !detailsValid" class="muted small-text">Fill in your name, a valid mobile number and your full address.</p>
    </aside>
  </section>
</template>
