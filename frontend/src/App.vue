<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { account } from './services/customerAuth';
import { cartCount } from './stores/cart';
import AccountView from './views/AccountView.vue';
import CartView from './views/CartView.vue';
import ShopView from './views/ShopView.vue';
import TrackView from './views/TrackView.vue';

// Pages are addressed with the part after # (for example #/cart), so the site is one static file.
const current = () => location.hash.replace(/^#/, '') || '/';
const route = ref(current());
const onHashChange = () => {
  route.value = current();
  window.scrollTo(0, 0);
};
onMounted(() => window.addEventListener('hashchange', onHashChange));
onUnmounted(() => window.removeEventListener('hashchange', onHashChange));

const page = computed(() => {
  if (route.value.startsWith('/cart')) return 'cart';
  if (route.value.startsWith('/track')) return 'track';
  if (route.value.startsWith('/account')) return 'account';
  return 'shop';
});
</script>

<template>
  <header class="topbar">
    <div class="topbar-inner">
      <a class="brand" href="#/">🧺 Fresh Basket</a>
      <nav aria-label="Main">
        <a href="#/" :class="{ on: page === 'shop' }">Shop</a>
        <a href="#/track" :class="{ on: page === 'track' }">Track order</a>
        <a href="#/account" :class="{ on: page === 'account' }">{{ account.token ? 'My orders' : 'Sign in' }}</a>
        <a href="#/cart" class="cart-link" :class="{ on: page === 'cart' }">
          Cart <span v-if="cartCount" class="count">{{ cartCount }}</span>
        </a>
      </nav>
    </div>
  </header>

  <main>
    <CartView v-if="page === 'cart'" />
    <TrackView v-else-if="page === 'track'" />
    <AccountView v-else-if="page === 'account'" />
    <ShopView v-else />
  </main>

  <footer class="footer">
    <p>
      Groceries can't be returned for a change of mind. If something arrives wrong, damaged, expired or missing, or
      doesn't arrive at all, report it from <a href="#/track">Track order</a> or from your account and we'll refund or
      replace it.
    </p>
  </footer>
</template>
