<script setup>
import { computed, onMounted, reactive, ref } from 'vue';
import { adminSignIn } from '../../services/adminAuth';
import { api } from '../../services/api';
import { DECISION_LABEL, REASON_LABEL, STATUS_LABEL, dateTime, rupees } from '../../utils/format';

const orders = ref([]);
const loading = ref(true);
const error = ref('');
const busyId = ref('');
const filter = ref('TODO');

const NEXT = {
  PLACED: { to: 'ACCEPTED', label: 'Accept order' },
  ACCEPTED: { to: 'PACKED', label: 'Mark as packed' },
  PACKED: { to: 'DISPATCHED', label: 'Book courier & dispatch' },
  DISPATCHED: { to: 'DELIVERED', label: 'Mark delivered (cash collected)' },
};
const isOpen = (o) => o.status in NEXT;
const filters = computed(() => [
  ['TODO', 'To do', orders.value.filter(isOpen).length],
  ['ISSUES', 'Problems', orders.value.filter((o) => o.issue?.status === 'OPEN').length],
  ['DELIVERED', 'Delivered', null],
  ['CANCELLED', 'Cancelled', null],
  ['ALL', 'All', null],
]);
const shown = computed(() =>
  orders.value.filter((o) => {
    if (filter.value === 'ALL') return true;
    if (filter.value === 'TODO') return isOpen(o);
    if (filter.value === 'ISSUES') return o.issue?.status === 'OPEN';
    return o.status === filter.value;
  }),
);

async function load() {
  loading.value = true;
  error.value = '';
  try {
    orders.value = (await api('/admin/orders', { signIn: adminSignIn })).items;
  } catch (e) {
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}
onMounted(load);

function replace(updated) {
  orders.value = orders.value.map((o) => (o.id === updated.id ? updated : o));
}

async function change(order, path, body) {
  busyId.value = order.id;
  error.value = '';
  try {
    replace(await api(`/admin/orders/${order.id}/${path}`, { method: 'PATCH', signIn: adminSignIn, body }));
    return true;
  } catch (e) {
    // 409 means the order changed under us: show the latest, then say why nothing happened.
    if (e.status === 409) await load();
    error.value = `${order.id}: ${e.message}`;
    return false;
  } finally {
    busyId.value = '';
  }
}

// Dispatching needs the courier booking details first.
const dispatch = reactive({ orderId: '', courier: '', trackingRef: '' });
function advance(order) {
  const next = NEXT[order.status];
  if (next.to === 'DISPATCHED') Object.assign(dispatch, { orderId: order.id, courier: '', trackingRef: '' });
  else change(order, 'status', { status: next.to });
}
async function confirmDispatch(order) {
  const ok = await change(order, 'status', { status: 'DISPATCHED', courier: dispatch.courier, trackingRef: dispatch.trackingRef });
  if (ok) dispatch.orderId = '';
}
function cancel(order) {
  const returned = order.status === 'DISPATCHED' ? 'Stock will NOT be put back.' : 'Stock will be put back.';
  if (window.confirm(`Cancel order ${order.id}? ${returned}`)) change(order, 'status', { status: 'CANCELLED' });
}

const resolutions = reactive({});
function resolution(order) {
  return (resolutions[order.id] ||= { decision: 'REFUND', note: '', refundRef: '' });
}
</script>

<template>
  <div>
    <div class="toolbar">
      <div class="chips">
        <button v-for="[key, label, count] in filters" :key="key" type="button" :class="{ on: filter === key }" @click="filter = key">
          {{ label }}<span v-if="count" class="count">{{ count }}</span>
        </button>
      </div>
      <button type="button" class="btn small ghost" :disabled="loading" @click="load">{{ loading ? 'Loading…' : 'Refresh' }}</button>
    </div>
    <p v-if="error" class="notice error">{{ error }}</p>
    <p v-if="!loading && !shown.length" class="muted">No orders here.</p>

    <article v-for="o in shown" :key="o.id" class="panel order">
      <div class="order-head">
        <div>
          <strong class="order-id">{{ o.id }}</strong>
          <div class="muted">{{ dateTime(o.createdAt) }} · {{ rupees(o.total) }} · cash on delivery</div>
        </div>
        <span class="badge" :class="o.status.toLowerCase()">{{ STATUS_LABEL[o.status] }}</span>
      </div>

      <div class="order-body">
        <div>
          <strong>{{ o.customer.name }}</strong> · <a :href="`tel:${o.customer.phone}`">{{ o.customer.phone }}</a>
          <div class="muted">{{ o.customer.address }}, {{ o.customer.pin }}</div>
          <div class="muted">{{ o.accountId ? `Account: ${o.accountEmail || 'signed-in customer'}` : 'Guest order' }}</div>
          <!-- TODO(courier): the tracking number is recorded when the order is dispatched. Editing
               it afterwards and linking to the courier's tracking page are not built yet
               (see OrderService.java). -->
          <div v-if="o.trackingRef" class="muted">Courier: {{ o.courier }} · {{ o.trackingRef }}</div>
        </div>
        <ul class="pick-list">
          <li v-for="l in o.items" :key="l.productId">{{ l.qty }} × {{ l.title }} <span class="muted">({{ l.unit }})</span></li>
        </ul>
      </div>

      <div v-if="o.issue" class="notice" :class="o.issue.status === 'OPEN' ? 'warn' : 'ok'">
        <strong>Customer problem:</strong> {{ REASON_LABEL[o.issue.reason] }}
        <span v-if="o.issue.note"> · “{{ o.issue.note }}”</span>
        <form v-if="o.issue.status === 'OPEN'" class="form inline" @submit.prevent="change(o, 'issue', resolution(o))">
          <label>
            Decision
            <select v-model="resolution(o).decision">
              <option v-for="(label, key) in DECISION_LABEL" :key="key" :value="key">{{ label }}</option>
            </select>
          </label>
          <label>Note to customer <input v-model.trim="resolution(o).note" maxlength="500" /></label>
          <label>Refund reference <input v-model.trim="resolution(o).refundRef" maxlength="60" placeholder="Optional" /></label>
          <button class="btn small" :disabled="busyId === o.id">Resolve</button>
        </form>
        <div v-else>
          Resolved: <strong>{{ DECISION_LABEL[o.issue.decision] }}</strong>
          <span v-if="o.issue.refundRef"> · ref {{ o.issue.refundRef }}</span>
          <span class="muted"> · {{ o.issue.resolvedBy }}, {{ dateTime(o.issue.resolvedAt) }}</span>
        </div>
      </div>

      <form v-if="dispatch.orderId === o.id" class="form inline" @submit.prevent="confirmDispatch(o)">
        <label>Courier <input v-model.trim="dispatch.courier" minlength="2" maxlength="60" placeholder="e.g. Dunzo, Porter" required /></label>
        <label>Tracking / booking reference <input v-model.trim="dispatch.trackingRef" minlength="2" maxlength="60" required /></label>
        <button class="btn small" :disabled="busyId === o.id">Dispatch</button>
        <button type="button" class="btn small ghost" @click="dispatch.orderId = ''">Back</button>
      </form>
      <p v-else-if="isOpen(o)" class="actions">
        <button type="button" class="btn small" :disabled="busyId === o.id" @click="advance(o)">{{ NEXT[o.status].label }}</button>
        <button type="button" class="btn small danger" :disabled="busyId === o.id" @click="cancel(o)">Cancel order</button>
      </p>
    </article>
  </div>
</template>
