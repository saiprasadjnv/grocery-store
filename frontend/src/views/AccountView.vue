<script setup>
// The customer's account: sign in or create one; once signed in, the Orders tab lists their orders.
import { ref, watch } from 'vue';
import AccountForms from '../components/AccountForms.vue';
import OrderDetails from '../components/OrderDetails.vue';
import { api } from '../services/api';
import { account, customerSignIn, signOut } from '../services/customerAuth';
import { STATUS_LABEL, dateTime, rupees } from '../utils/format';

const orders = ref([]);
const loading = ref(false);
const error = ref('');
const openId = ref('');

async function load() {
  loading.value = true;
  error.value = '';
  try {
    orders.value = (await api('/account/orders', { signIn: customerSignIn })).items;
    // With a single order there is nothing to choose between, so show it straight away.
    if (orders.value.length === 1) openId.value = orders.value[0].id;
  } catch (e) {
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}

function replace(updated) {
  orders.value = orders.value.map((o) => (o.id === updated.id ? updated : o));
}

watch(
  () => account.token,
  (token) => {
    orders.value = [];
    openId.value = '';
    if (token) load();
  },
  { immediate: true },
);
</script>

<template>
  <section v-if="!account.token" class="narrow">
    <h1>Your account</h1>
    <p class="muted">
      With an account, all your orders are kept in one place. You can also order without one and track that order with
      its order ID.
    </p>
    <AccountForms />
  </section>

  <section v-else class="narrow">
    <div class="page-head">
      <h1>My account</h1>
      <span class="muted">{{ account.email }} · <button type="button" class="link" @click="signOut">Sign out</button></span>
    </div>
    <div class="tabs" role="tablist">
      <button type="button" role="tab" aria-selected="true" class="on">Orders</button>
    </div>

    <div class="toolbar">
      <span class="muted">{{ loading ? 'Loading…' : `${orders.length} ${orders.length === 1 ? 'order' : 'orders'}` }}</span>
      <button type="button" class="btn small ghost" :disabled="loading" @click="load">Refresh</button>
    </div>
    <p v-if="error" class="notice error">{{ error }}</p>

    <div v-if="!loading && !error && !orders.length" class="panel center">
      <div class="big-emoji" aria-hidden="true">🧺</div>
      <p>No orders yet. Orders you place while signed in appear here.</p>
      <p><a class="btn" href="#/">Browse products</a></p>
    </div>

    <article v-for="o in orders" :key="o.id" class="panel order">
      <OrderDetails v-if="openId === o.id" :order="o" mine @update="replace" />
      <button v-else type="button" class="order-row" @click="openId = o.id">
        <span>
          <strong class="order-id">{{ o.id }}</strong>
          <span class="muted">{{ dateTime(o.createdAt) }} · {{ rupees(o.total) }}</span>
        </span>
        <span class="badge" :class="o.status.toLowerCase()">{{ STATUS_LABEL[o.status] }}</span>
      </button>
    </article>
  </section>
</template>
