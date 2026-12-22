<script setup>
// Sign in, create an account, confirm the email address, and reset a forgotten password.
import { computed, reactive, ref } from 'vue';
import { confirmSignUp, forgotPassword, resendCode, resetPassword, signIn, signUp } from '../services/customerAuth';

// signin | signup | confirm (enter the emailed code) | forgot | reset (code + new password)
const mode = ref('signin');
const form = reactive({ email: '', password: '', code: '', newPassword: '' });
const busy = ref(false);
const error = ref('');
const info = ref('');

function show(next, message = '') {
  mode.value = next;
  error.value = '';
  info.value = message;
  form.code = '';
}

const button = computed(
  () =>
    ({
      signin: 'Sign in',
      signup: 'Create account',
      confirm: 'Confirm email',
      forgot: 'Email me a code',
      reset: 'Save password and sign in',
    })[mode.value],
);

async function submit() {
  busy.value = true;
  error.value = '';
  try {
    if (mode.value === 'signin') {
      const result = await signIn(form.email, form.password);
      if (result.needsConfirmation) {
        await resendCode(form.email);
        show('confirm', `Your email address isn't confirmed yet. We've sent a new code to ${form.email}.`);
      }
    } else if (mode.value === 'signup') {
      await signUp(form.email, form.password);
      show('confirm', `We've emailed a 6-digit code to ${form.email}. Enter it to finish.`);
    } else if (mode.value === 'confirm') {
      await confirmSignUp(form.email, form.code);
      // The password is still in the form from the step before, so sign straight in.
      if (form.password) await signIn(form.email, form.password);
      else show('signin', 'Email confirmed. Sign in to continue.');
    } else if (mode.value === 'forgot') {
      await forgotPassword(form.email);
      show('reset', `If ${form.email} has an account, we've emailed it a code.`);
    } else {
      await resetPassword(form.email, form.code, form.newPassword);
      await signIn(form.email, form.newPassword);
    }
  } catch (e) {
    error.value = e.message;
  } finally {
    busy.value = false;
  }
}

async function resend() {
  error.value = '';
  try {
    await resendCode(form.email);
    info.value = `We've sent a new code to ${form.email}.`;
  } catch (e) {
    error.value = e.message;
  }
}
</script>

<template>
  <div>
    <div v-if="mode === 'signin' || mode === 'signup'" class="tabs" role="tablist">
      <button type="button" role="tab" :aria-selected="mode === 'signin'" :class="{ on: mode === 'signin' }" @click="show('signin')">Sign in</button>
      <button type="button" role="tab" :aria-selected="mode === 'signup'" :class="{ on: mode === 'signup' }" @click="show('signup')">Create account</button>
    </div>

    <form class="form panel" @submit.prevent="submit">
      <p v-if="info" class="notice ok">{{ info }}</p>

      <label v-if="mode !== 'confirm' && mode !== 'reset'">
        Email
        <input v-model.trim="form.email" type="email" autocomplete="username" required />
      </label>
      <label v-if="mode === 'signin' || mode === 'signup'">
        Password
        <input
          v-model="form.password"
          type="password"
          :autocomplete="mode === 'signup' ? 'new-password' : 'current-password'"
          :minlength="mode === 'signup' ? 8 : undefined"
          required
        />
      </label>
      <p v-if="mode === 'signup'" class="muted small-text">At least 8 characters, with a lower-case letter and a number.</p>

      <label v-if="mode === 'confirm' || mode === 'reset'">
        Code from the email
        <input v-model.trim="form.code" inputmode="numeric" autocomplete="one-time-code" maxlength="6" pattern="[0-9]{6}" required />
      </label>
      <template v-if="mode === 'reset'">
        <label>
          New password
          <input v-model="form.newPassword" type="password" autocomplete="new-password" minlength="8" required />
        </label>
        <p class="muted small-text">At least 8 characters, with a lower-case letter and a number.</p>
      </template>

      <p v-if="error" class="notice error">{{ error }}</p>
      <button class="btn block" :disabled="busy">{{ busy ? 'Please wait…' : button }}</button>

      <p class="form-links">
        <button v-if="mode === 'signin'" type="button" class="link" @click="show('forgot')">Forgot your password?</button>
        <button v-if="mode === 'confirm'" type="button" class="link" @click="resend">Send the code again</button>
        <button v-if="mode !== 'signin' && mode !== 'signup'" type="button" class="link" @click="show('signin')">Back to sign in</button>
      </p>

      <!-- TODO(sso): PLACEHOLDER. Replace this note with a "Continue with ..." button per entry
           in SSO_PROVIDERS, each calling signInWithProvider() from services/customerAuth.js. -->
      <p v-if="mode === 'signin' || mode === 'signup'" class="muted small-text coming-soon">
        Sign-in with Google, Facebook or Apple is coming soon.
      </p>
    </form>
  </div>
</template>
