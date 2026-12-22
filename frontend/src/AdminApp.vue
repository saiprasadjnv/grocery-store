<script setup>
import AdminView from './views/AdminView.vue';
</script>

<template>
  <header class="topbar">
    <div class="topbar-inner">
      <a class="brand" href="/admin">🧺 Fresh Basket <span class="tag">Admin</span></a>
      <nav aria-label="Main">
        <a href="/">View the shop</a>
      </nav>
    </div>
  </header>

  <main class="wide">
    <AdminView />
  </main>
</template>
