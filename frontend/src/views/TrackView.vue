<script setup>
// Tracking by order ID: all a guest has, and all that is needed. The ID is shown when the order
// is placed. Signed-in customers also find their orders under My orders.
import { onMounted, ref } from 'vue';
import OrderDetails from '../components/OrderDetails.vue';
import { api } from '../services/api';
import { account } from '../services/customerAuth';

function lastOrderId() {
  try {
    return JSON.parse(localStorage.getItem('lastOrder'))?.id || '';
  } catch {
    return '';
  }
}

const orderId = ref(lastOrderId());
const order = ref(null);
const loading = ref(false);
const error = ref('');

async function find() {
  loading.value = true;
  error.value = '';
  try {
    order.value = await api('/orders/lookup', { method: 'POST', body: { orderId: orderId.value.trim().toUpperCase() } });
  } catch (e) {
    order.value = null;
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}
onMounted(() => {
  if (orderId.value) find();
});
</script>

<template>
  <section class="narrow">
    <h1>Track your order</h1>
    <form class="form inline" @submit.prevent="find">
      <label>
        Order ID
        <input v-model="orderId" placeholder="GR-XXXXXX-XXXX-XXXX" autocapitalize="characters" autocomplete="off" required />
      </label>
      <button class="btn" :disabled="loading">{{ loading ? 'Looking…' : 'Find order' }}</button>
    </form>
    <p class="muted small-text">
      Your order ID was shown when you placed the order.
      <template v-if="account.token">Orders placed while signed in are also under <a href="#/account">My orders</a>.</template>
      <template v-else>If you ordered while signed in, <a href="#/account">sign in</a> to see all your orders.</template>
    </p>
    <p v-if="error" class="notice error">{{ error }}</p>

    <div v-if="order" class="panel">
      <OrderDetails :order="order" @update="order = $event" />
    </div>
  </section>
</template>
