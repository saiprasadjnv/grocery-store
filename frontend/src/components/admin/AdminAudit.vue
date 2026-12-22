<script setup>
import { onMounted, ref } from 'vue';
import { adminSignIn } from '../../services/adminAuth';
import { api } from '../../services/api';
import { dateTime } from '../../utils/format';

const entries = ref([]);
const loading = ref(true);
const error = ref('');

const ACTION_LABEL = {
  PRODUCT_CREATED: 'Product added',
  PRODUCT_UPDATED: 'Product changed',
  STOCK_ADJUSTED: 'Stock adjusted',
  PICTURE_ADDED: 'Picture added',
  PICTURES_CHANGED: 'Pictures changed',
  PIN_SAVED: 'Delivery area saved',
  PIN_REMOVED: 'Delivery area removed',
  ORDER_STATUS: 'Order status changed',
  ISSUE_RESOLVED: 'Problem resolved',
};

onMounted(async () => {
  try {
    entries.value = (await api('/admin/audit', { signIn: adminSignIn })).items;
  } catch (e) {
    error.value = e.message;
  } finally {
    loading.value = false;
  }
});
</script>

<template>
  <div>
    <p class="muted">The latest 100 changes made by admins. Entries can't be edited or removed from this screen.</p>
    <p v-if="error" class="notice error">{{ error }}</p>
    <p v-if="loading" class="muted">Loading…</p>
    <p v-else-if="!entries.length && !error" class="muted">Nothing yet.</p>
    <div class="table-wrap">
      <table v-if="entries.length">
        <thead>
          <tr><th>When</th><th>Who</th><th>What</th><th>Item</th><th>Details</th></tr>
        </thead>
        <tbody>
          <tr v-for="e in entries" :key="e.id">
            <td>{{ dateTime(e.at) }}</td>
            <td>{{ e.actor }}</td>
            <td>{{ ACTION_LABEL[e.action] || e.action }}</td>
            <td>{{ e.target }}</td>
            <td>{{ e.detail }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
