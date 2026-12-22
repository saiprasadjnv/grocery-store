<script setup>
import { reactive, ref } from 'vue';
import { completeNewPassword, session, signIn, signOut } from '../services/adminAuth';
import AdminAreas from '../components/admin/AdminAreas.vue';
import AdminAudit from '../components/admin/AdminAudit.vue';
import AdminOrders from '../components/admin/AdminOrders.vue';
import AdminProducts from '../components/admin/AdminProducts.vue';

const tabs = [
  ['orders', 'Orders'],
  ['products', 'Products & stock'],
  ['areas', 'Delivery areas'],
  ['audit', 'Activity log'],
];
const tab = ref('orders');

const form = reactive({ email: '', password: '', newPassword: '' });
const pendingSession = ref(null); // set when a temporary password must be replaced
const busy = ref(false);
const error = ref('');

async function submit() {
  busy.value = true;
  error.value = '';
  try {
    if (pendingSession.value) {
      await completeNewPassword(form.email, form.newPassword, pendingSession.value);
      pendingSession.value = null;
    } else {
      const result = await signIn(form.email, form.password);
      if (result.newPasswordRequired) pendingSession.value = result.session;
    }
    if (session.token) Object.assign(form, { password: '', newPassword: '' });
  } catch (e) {
    error.value = e.message;
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <section v-if="!session.token" class="narrow">
    <h1>Admin sign-in</h1>
    <form class="form panel" @submit.prevent="submit">
      <template v-if="!pendingSession">
        <label>
          Email
          <input v-model.trim="form.email" type="email" autocomplete="username" required />
        </label>
        <label>
          Password
          <input v-model="form.password" type="password" autocomplete="current-password" required />
        </label>
      </template>
      <template v-else>
        <p class="notice ok">First sign-in: choose your own password to replace the temporary one.</p>
        <label>
          New password
          <input v-model="form.newPassword" type="password" autocomplete="new-password" minlength="12" required />
        </label>
        <p class="muted small-text">At least 12 characters, with upper and lower case letters and a number.</p>
      </template>
      <p v-if="error" class="notice error">{{ error }}</p>
      <button class="btn block" :disabled="busy">{{ busy ? 'Please wait…' : pendingSession ? 'Save password and sign in' : 'Sign in' }}</button>
    </form>
  </section>

  <section v-else>
    <div class="page-head">
      <h1>Store admin</h1>
      <span class="muted">{{ session.email }} · <button type="button" class="link" @click="signOut">Sign out</button></span>
    </div>
    <div class="tabs" role="tablist">
      <button v-for="[key, label] in tabs" :key="key" type="button" role="tab" :aria-selected="tab === key" :class="{ on: tab === key }" @click="tab = key">
        {{ label }}
      </button>
    </div>
    <AdminOrders v-if="tab === 'orders'" />
    <AdminProducts v-else-if="tab === 'products'" />
    <AdminAreas v-else-if="tab === 'areas'" />
    <AdminAudit v-else />
  </section>
</template>
