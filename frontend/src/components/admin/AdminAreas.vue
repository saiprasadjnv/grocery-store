<script setup>
import { onMounted, reactive, ref } from 'vue';
import { adminSignIn } from '../../services/adminAuth';
import { api } from '../../services/api';
import { rupees } from '../../utils/format';

const areas = ref([]);
const loading = ref(true);
const error = ref('');
const form = reactive({ pin: '', feeRupees: '', eta: '' });

async function load() {
  loading.value = true;
  try {
    areas.value = (await api('/admin/pins', { signIn: adminSignIn })).items;
  } catch (e) {
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}
onMounted(load);

async function run(action) {
  error.value = '';
  try {
    await action();
    await load();
  } catch (e) {
    error.value = e.message;
  }
}

const save = () =>
  run(async () => {
    await api(`/admin/pins/${form.pin}`, {
      method: 'PUT',
      signIn: adminSignIn,
      body: { deliveryFee: Math.round(Number(form.feeRupees) * 100), eta: form.eta, active: true },
    });
    Object.assign(form, { pin: '', feeRupees: '', eta: '' });
  });
const toggle = (a) =>
  run(() => api(`/admin/pins/${a.id}`, { method: 'PUT', signIn: adminSignIn, body: { deliveryFee: a.deliveryFee, eta: a.eta, active: !a.active } }));
const remove = (a) => {
  if (window.confirm(`Stop delivering to ${a.id}?`)) run(() => api(`/admin/pins/${a.id}`, { method: 'DELETE', signIn: adminSignIn }));
};
const edit = (a) => Object.assign(form, { pin: a.id, feeRupees: a.deliveryFee / 100, eta: a.eta });
</script>

<template>
  <div>
    <form class="form inline panel" @submit.prevent="save">
      <label>PIN code <input v-model.trim="form.pin" inputmode="numeric" pattern="[1-9][0-9]{5}" maxlength="6" required /></label>
      <label>Delivery fee (₹) <input v-model="form.feeRupees" type="number" min="0" step="1" required /></label>
      <label>Delivery window <input v-model.trim="form.eta" maxlength="60" placeholder="Same day, 4-8 pm" required /></label>
      <button class="btn small">Save area</button>
    </form>
    <p v-if="error" class="notice error">{{ error }}</p>
    <p v-if="loading" class="muted">Loading…</p>

    <div class="table-wrap">
      <table v-if="areas.length">
        <thead>
          <tr><th>PIN code</th><th class="num">Delivery fee</th><th>Delivery window</th><th>Status</th><th></th></tr>
        </thead>
        <tbody>
          <tr v-for="a in areas" :key="a.id">
            <td>{{ a.id }}</td>
            <td class="num">{{ rupees(a.deliveryFee) }}</td>
            <td>{{ a.eta }}</td>
            <td><span class="badge" :class="a.active ? 'delivered' : 'grey'">{{ a.active ? 'Delivering' : 'Paused' }}</span></td>
            <td class="row-actions">
              <button type="button" class="link" @click="edit(a)">Edit</button>
              <button type="button" class="link" @click="toggle(a)">{{ a.active ? 'Pause' : 'Resume' }}</button>
              <button type="button" class="link danger-text" @click="remove(a)">Remove</button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
