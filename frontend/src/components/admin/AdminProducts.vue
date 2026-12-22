<script setup>
import { computed, onMounted, ref } from 'vue';
import { adminSignIn } from '../../services/adminAuth';
import { api } from '../../services/api';
import { loadCatalog } from '../../stores/catalog';
import { rupees } from '../../utils/format';
import ProductPictures from './ProductPictures.vue';

const products = ref([]);
const pictureBase = ref(''); // where uploaded pictures are served from
const loading = ref(true);
const error = ref('');
const editing = ref(null);
const saving = ref(false);
const saveError = ref('');
const justAdded = ref(false);

const categories = computed(() => [...new Set(products.value.map((p) => p.category))]);

// Stock adjustment: add what a delivery brought, or take off what was damaged or miscounted.
const adjusting = ref(null); // { product, change, reason }
const adjustError = ref('');

function adjust(p) {
  adjustError.value = '';
  editing.value = null;
  adjusting.value = { product: p, change: '', reason: '' };
  window.scrollTo(0, 0);
}

async function applyAdjustment() {
  const a = adjusting.value;
  saving.value = true;
  adjustError.value = '';
  try {
    const updated = await api(`/admin/products/${a.product.id}/stock`, {
      method: 'POST',
      signIn: adminSignIn,
      body: { change: Math.round(Number(a.change)), reason: a.reason },
    });
    products.value = products.value.map((p) => (p.id === updated.id ? updated : p));
    adjusting.value = null;
    loadCatalog(true); // refresh the storefront copy too
  } catch (err) {
    adjustError.value = err.message;
    if (err.status === 409) await load();
  } finally {
    saving.value = false;
  }
}

async function load() {
  loading.value = true;
  error.value = '';
  try {
    const data = await api('/admin/products', { signIn: adminSignIn });
    products.value = data.items;
    pictureBase.value = data.pictureBase || '';
    // If the product being edited was reloaded, show its pictures as they are now.
    const fresh = editing.value?.id && data.items.find((p) => p.id === editing.value.id);
    if (fresh) editing.value.pictures = fresh.pictures;
  } catch (e) {
    error.value = e.message;
  } finally {
    loading.value = false;
  }
}
onMounted(load);

/** " · 3 pictures" for the product list; nothing for a product without pictures. */
function pictureCount(p) {
  const n = p.pictures?.length;
  return n ? ` · ${n} ${n === 1 ? 'picture' : 'pictures'}` : '';
}

// A picture was added, moved or removed: the server has already saved it.
function picturesChanged(updated) {
  products.value = products.value.map((p) => (p.id === updated.id ? updated : p));
  if (editing.value?.id === updated.id) editing.value.pictures = updated.pictures;
  loadCatalog(true); // refresh the storefront copy too
}

function add() {
  adjusting.value = null;
  saveError.value = '';
  justAdded.value = false;
  editing.value = { id: null, title: '', sku: '', category: '', unit: '', priceRupees: '', stock: 0, emoji: '', imageUrl: '', active: true };
}
function edit(p) {
  adjusting.value = null;
  saveError.value = '';
  justAdded.value = false;
  editing.value = { ...p, priceRupees: p.price / 100 };
  window.scrollTo(0, 0);
}

async function save() {
  const e = editing.value;
  saving.value = true;
  saveError.value = '';
  try {
    const saved = await api(e.id ? `/admin/products/${e.id}` : '/admin/products', {
      method: e.id ? 'PUT' : 'POST',
      signIn: adminSignIn,
      body: {
        title: e.title,
        sku: e.sku,
        category: e.category,
        unit: e.unit,
        price: Math.round(Number(e.priceRupees) * 100),
        stock: Math.round(Number(e.stock)),
        emoji: e.emoji || '',
        imageUrl: e.imageUrl || '',
        active: e.active,
      },
    });
    // A new product stays open, now that it exists, so pictures can be added to it.
    justAdded.value = !e.id;
    editing.value = e.id ? null : { ...saved, priceRupees: saved.price / 100 };
    await load();
    loadCatalog(true); // refresh the storefront copy too
  } catch (err) {
    saveError.value = err.message;
    if (err.status === 409) await load();
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <div>
    <form v-if="editing" class="form panel grid-form" @submit.prevent="save">
      <h2>{{ editing.id ? 'Edit product' : 'Add product' }}</h2>
      <label>Name <input v-model.trim="editing.title" maxlength="80" required /></label>
      <label>SKU <input v-model.trim="editing.sku" maxlength="32" required /></label>
      <label>
        Category
        <input v-model.trim="editing.category" list="categories" maxlength="40" required />
        <datalist id="categories"><option v-for="c in categories" :key="c" :value="c" /></datalist>
      </label>
      <label>Unit <input v-model.trim="editing.unit" maxlength="20" placeholder="1 kg, 500 ml, 6 pack" required /></label>
      <label>Price (₹) <input v-model="editing.priceRupees" type="number" min="0.01" step="0.01" required /></label>
      <label>Stock <input v-model="editing.stock" type="number" min="0" step="1" required /></label>
      <label>Emoji <input v-model.trim="editing.emoji" maxlength="8" placeholder="Shown if there is no photo" /></label>
      <label>Photo link <input v-model.trim="editing.imageUrl" type="url" maxlength="300" placeholder="https://… (optional)" /></label>
      <label class="check"><input v-model="editing.active" type="checkbox" /> Show in the shop</label>
      <p v-if="justAdded" class="notice ok">Product added. You can add its pictures below.</p>
      <p v-if="saveError" class="notice error">{{ saveError }}</p>
      <p class="actions">
        <button class="btn" :disabled="saving">{{ saving ? 'Saving…' : 'Save' }}</button>
        <button type="button" class="btn ghost" @click="editing = null">{{ justAdded ? 'Done' : 'Cancel' }}</button>
      </p>
      <p v-if="!editing.id" class="muted small-text">Save the product first; then you can upload its pictures.</p>
    </form>

    <ProductPictures v-if="editing?.id" :product="editing" :base="pictureBase" @update="picturesChanged" @reload="load" />

    <form v-if="adjusting" class="form panel grid-form" @submit.prevent="applyAdjustment">
      <h2>Adjust stock: {{ adjusting.product.title }} <span class="muted">({{ adjusting.product.stock }} in stock)</span></h2>
      <label>
        Add or remove
        <input v-model="adjusting.change" type="number" step="1" min="-1000000" max="1000000" placeholder="20 to add, -3 to remove" required />
      </label>
      <label>Reason <input v-model.trim="adjusting.reason" maxlength="100" placeholder="Delivery received, damaged, recount… (optional)" /></label>
      <p v-if="adjustError" class="notice error">{{ adjustError }}</p>
      <p class="actions">
        <button class="btn" :disabled="saving">{{ saving ? 'Saving…' : 'Apply' }}</button>
        <button type="button" class="btn ghost" @click="adjusting = null">Cancel</button>
      </p>
    </form>

    <div class="toolbar">
      <span class="muted">{{ products.length }} products</span>
      <button v-if="!editing && !adjusting" type="button" class="btn small" @click="add">Add product</button>
    </div>
    <p v-if="error" class="notice error">{{ error }}</p>
    <p v-if="loading" class="muted">Loading…</p>

    <div class="table-wrap">
      <table v-if="products.length">
        <thead>
          <tr><th>Product</th><th>SKU</th><th>Category</th><th class="num">Price</th><th class="num">Stock</th><th>Shop</th><th></th></tr>
        </thead>
        <tbody>
          <tr v-for="p in products" :key="p.id">
            <td>
              <img v-if="p.pictures?.length" class="mini" :src="`${pictureBase}/${p.pictures[0]}`" alt="" loading="lazy" />
              <template v-else>{{ p.emoji }}</template>
              {{ p.title }} <span class="muted">{{ p.unit }}{{ pictureCount(p) }}</span>
            </td>
            <td>{{ p.sku }}</td>
            <td>{{ p.category }}</td>
            <td class="num">{{ rupees(p.price) }}</td>
            <td class="num"><span :class="{ low: p.stock <= 5 }">{{ p.stock }}</span></td>
            <td><span class="badge" :class="p.active ? 'delivered' : 'grey'">{{ p.active ? 'Visible' : 'Hidden' }}</span></td>
            <td>
              <div class="row-actions">
                <button type="button" class="link" @click="adjust(p)">Adjust stock</button>
                <button type="button" class="link" @click="edit(p)">Edit</button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
