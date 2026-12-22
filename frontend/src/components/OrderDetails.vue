<script setup>
// One order as a customer sees it: progress, courier, items, totals, and reporting a problem.
// Used on the Track page (anyone with the order ID; personal details are masked) and under
// My orders (the signed-in customer who placed it; full details).
import { computed, reactive } from 'vue';
import { api } from '../services/api';
import { customerSignIn } from '../services/customerAuth';
import { DECISION_LABEL, REASON_LABEL, STATUSES, STATUS_LABEL, dateTime, rupees } from '../utils/format';

const props = defineProps({
  order: { type: Object, required: true },
  /** True when the signed-in customer owns this order. Otherwise it was found by order ID alone. */
  mine: { type: Boolean, default: false },
});
const emit = defineEmits(['update']);

const step = computed(() => STATUSES.indexOf(props.order.status));

const issue = reactive({ open: false, reason: 'WRONG_ITEM', note: '', phone: '', sending: false, error: '' });
async function reportIssue() {
  issue.sending = true;
  issue.error = '';
  try {
    const updated = props.mine
      ? await api(`/account/orders/${props.order.id}/issues`, {
          method: 'POST',
          signIn: customerSignIn,
          body: { reason: issue.reason, note: issue.note },
        })
      : // Without an account, the phone number the order was placed with shows it is yours.
        await api(`/orders/${props.order.id}/issues`, {
          method: 'POST',
          body: { phone: issue.phone.trim(), reason: issue.reason, note: issue.note },
        });
    issue.open = false;
    emit('update', updated);
  } catch (e) {
    issue.error = e.message;
  } finally {
    issue.sending = false;
  }
}
</script>

<template>
  <div class="order-details">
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

    <!-- TODO(courier): when couriers have tracking links, make the reference a link (see OrderService.java). -->
    <p v-if="order.trackingRef" class="notice ok">
      With {{ order.courier }} · tracking number <strong>{{ order.trackingRef }}</strong>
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
    <p class="muted">
      Delivering to {{ order.customer.name }}<template v-if="order.customer.address">, {{ order.customer.address }}</template>,
      PIN code {{ order.customer.pin }}
    </p>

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
        <label v-if="!mine">
          Mobile number used for this order
          <input v-model.trim="issue.phone" inputmode="numeric" maxlength="10" pattern="[6-9][0-9]{9}" placeholder="So we know the order is yours" required />
        </label>
        <p v-if="issue.error" class="notice error">{{ issue.error }}</p>
        <p class="actions">
          <button class="btn small" :disabled="issue.sending">{{ issue.sending ? 'Sending…' : 'Report problem' }}</button>
          <button type="button" class="btn small ghost" @click="issue.open = false">Cancel</button>
        </p>
      </form>
    </div>
  </div>
</template>
