<script setup>
import { computed, onMounted, reactive, ref } from 'vue';
import { api } from '../services/api';
import { DECISION_LABEL, REASON_LABEL, STATUSES, STATUS_LABEL, dateTime, rupees } from '../utils/format';

function lastOrder() {
  try {
    return JSON.parse(localStorage.getItem('lastOrder')) || {};
  } catch {
    return {};
  }
}
const saved = lastOrder();
const lookup = reactive({ orderId: saved.id || '', phone: saved.phone || '' });
const order = ref(null);
const loading = ref(false);
const error = ref('');

async function find() {
  loading.value = true;
  error.value = '';
  try {
    order.value = await api('/orders/lookup', {
      method: 'POST',
      body: { orderId: lookup.orderId.trim().toUpperCase(), phone: lookup.phone.trim() },
    });
  } catch (e) {
    order.value = null;
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}
onMounted(() => {
  if (lookup.orderId && lookup.phone) find();
});

const step = computed(() => STATUSES.indexOf(order.value?.status));

const issue = reactive({ open: false, reason: 'WRONG_ITEM', note: '', sending: false, error: '' });
async function reportIssue() {
  issue.sending = true;
  issue.error = '';
  try {
    order.value = await api(`/orders/${order.value.id}/issues`, {
      method: 'POST',
      body: { phone: lookup.phone.trim(), reason: issue.reason, note: issue.note },
    });
    issue.open = false;
  } catch (e) {
    issue.error = e.message;
  } finally {
    issue.sending = false;
  }
}
</script>

<template>
  <section class="narrow">
    <h1>Track your order</h1>
    <form class="form inline" @submit.prevent="find">
      <label>
        Order ID
        <input v-model="lookup.orderId" placeholder="GR-XXXXXX-XXXX" autocapitalize="characters" required />
      </label>
      <label>
        Mobile number
        <input v-model="lookup.phone" inputmode="numeric" maxlength="10" placeholder="Number used for the order" required />
      </label>
      <button class="btn" :disabled="loading">{{ loading ? 'Looking…' : 'Find order' }}</button>
    </form>
    <p v-if="error" class="notice error">{{ error }}</p>

    <div v-if="order" class="panel">
      <div class="order-head">
        <div>
          <strong class="order-id">{{ order.id }}</strong>
          <div class="muted">Placed {{ dateTime(order.createdAt) }}</div>
        </div>
        <span class="badge" :class="order.status.toLowerCase()">{{ STATUS_LABEL[order.status] }}</span>
      </div>

      <ol v-if="order.status !== 'CANCELLED'" class="steps">
        <li v-for="(s, i) in STATUSES" :key="s" :class="{ done: i <= step, current: i === step }">{{ STATUS_LABEL[s] }}</li>
      </ol>
      <p v-else class="notice error">This order was cancelled. Nothing is due.</p>

      <p v-if="order.trackingRef" class="notice ok">
        With {{ order.courier }} · tracking reference <strong>{{ order.trackingRef }}</strong>
      </p>
      <p v-else-if="order.eta && step >= 0 && step < 4" class="muted">Expected: {{ order.eta }}</p>

      <ul class="lines compact">
        <li v-for="l in order.items" :key="l.productId">
          <span class="line-emoji" aria-hidden="true">{{ l.emoji || '🛒' }}</span>
          <div class="line-main">{{ l.title }} <span class="muted">{{ l.unit }} × {{ l.qty }}</span></div>
          <strong>{{ rupees(l.lineTotal) }}</strong>
        </li>
      </ul>
      <dl>
        <div><dt>Items</dt><dd>{{ rupees(order.subtotal) }}</dd></div>
        <div><dt>Delivery</dt><dd>{{ rupees(order.deliveryFee) }}</dd></div>
        <div class="total">
          <dt>{{ order.paymentStatus === 'PAID' ? 'Paid in cash' : 'To pay on delivery' }}</dt>
          <dd>{{ rupees(order.total) }}</dd>
        </div>
      </dl>
      <p class="muted">Delivering to {{ order.customer.name }}, {{ order.customer.address }}, {{ order.customer.pin }}</p>

      <div v-if="order.issue" class="notice" :class="order.issue.status === 'OPEN' ? 'warn' : 'ok'">
        <strong>Problem reported:</strong> {{ REASON_LABEL[order.issue.reason] }}
        <div v-if="order.issue.status === 'OPEN'">We're reviewing it and will contact you on your mobile number.</div>
        <div v-else>
          Outcome: <strong>{{ DECISION_LABEL[order.issue.decision] }}</strong>
          <span v-if="order.issue.resolutionNote"> · {{ order.issue.resolutionNote }}</span>
        </div>
      </div>
      <div v-else>
        <button v-if="!issue.open" type="button" class="link" @click="issue.open = true">Something wrong with this order?</button>
        <form v-else class="form" @submit.prevent="reportIssue">
          <label>
            What went wrong?
            <select v-model="issue.reason">
              <option v-for="(label, key) in REASON_LABEL" :key="key" :value="key">{{ label }}</option>
            </select>
          </label>
          <label>
            Details (optional)
            <textarea v-model.trim="issue.note" rows="2" maxlength="500" placeholder="Which item, and what happened?"></textarea>
          </label>
          <p v-if="issue.error" class="notice error">{{ issue.error }}</p>
          <p class="actions">
            <button class="btn small" :disabled="issue.sending">{{ issue.sending ? 'Sending…' : 'Report problem' }}</button>
            <button type="button" class="btn small ghost" @click="issue.open = false">Cancel</button>
          </p>
        </form>
      </div>
    </div>
  </section>
</template>
