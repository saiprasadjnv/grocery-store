<script setup>
import { computed, onMounted, ref } from 'vue';
import { cart, cartCount, setQty } from '../stores/cart';
import { catalog, loadCatalog } from '../stores/catalog';
import { rupees } from '../utils/format';
import QtyStepper from '../components/QtyStepper.vue';

const search = ref('');
const category = ref('');
onMounted(() => loadCatalog());

const categories = computed(() => [...new Set(catalog.items.map((p) => p.category))]);
const visible = computed(() => {
  const q = search.value.trim().toLowerCase();
  return catalog.items.filter(
    (p) => (!category.value || p.category === category.value) && (!q || p.title.toLowerCase().includes(q)),
  );
});
const cartTotal = computed(() => catalog.items.reduce((sum, p) => sum + (cart.lines[p.id] || 0) * p.price, 0));
</script>

<template>
  <section>
    <div class="hero">
      <h1>Fresh groceries, delivered today</h1>
      <p>Pay cash on delivery. No account needed.</p>
      <input v-model="search" type="search" placeholder="Search for milk, rice, tomato…" aria-label="Search products" />
    </div>

    <div v-if="categories.length" class="chips" role="group" aria-label="Categories">
      <button type="button" :class="{ on: !category }" @click="category = ''">All</button>
      <button v-for="c in categories" :key="c" type="button" :class="{ on: category === c }" @click="category = c">
        {{ c }}
      </button>
    </div>

    <p v-if="catalog.error" class="notice error">
      {{ catalog.error }} <button type="button" class="link" @click="loadCatalog(true)">Try again</button>
    </p>
    <p v-else-if="!catalog.loaded" class="muted">Loading products…</p>
    <p v-else-if="!visible.length" class="muted">No products match your search.</p>

    <div class="grid">
      <article v-for="p in visible" :key="p.id" class="card" :class="{ out: p.stock <= 0 }">
        <div class="thumb">
          <img v-if="p.imageUrl" :src="p.imageUrl" :alt="p.title" loading="lazy" />
          <span v-else aria-hidden="true">{{ p.emoji || '🛒' }}</span>
        </div>
        <h2>{{ p.title }}</h2>
        <p class="muted">{{ p.unit }}</p>
        <div class="card-foot">
          <strong>{{ rupees(p.price) }}</strong>
          <span v-if="p.stock <= 0" class="badge grey">Out of stock</span>
          <QtyStepper v-else-if="cart.lines[p.id]" :qty="cart.lines[p.id]" :max="p.stock" @change="(q) => setQty(p.id, q, p.stock)" />
          <button v-else type="button" class="btn small" @click="setQty(p.id, 1, p.stock)">Add</button>
        </div>
      </article>
    </div>

    <a v-if="cartCount" href="#/cart" class="cart-bar">
      <span>{{ cartCount }} {{ cartCount === 1 ? 'item' : 'items' }} · {{ rupees(cartTotal) }}</span>
      <span>View cart →</span>
    </a>
  </section>
</template>
