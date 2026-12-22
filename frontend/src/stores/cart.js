import { computed, reactive, watch } from 'vue';

export const MAX_PER_ITEM = 20;

function saved() {
  try {
    return JSON.parse(localStorage.getItem('cart')) || {};
  } catch {
    return {};
  }
}

// lines: productId -> quantity. Kept in the browser so the cart survives a reload.
export const cart = reactive({ lines: saved() });
watch(() => cart.lines, (lines) => localStorage.setItem('cart', JSON.stringify(lines)), { deep: true });

export const cartCount = computed(() => Object.values(cart.lines).reduce((a, b) => a + b, 0));

export function setQty(productId, qty, available = MAX_PER_ITEM) {
  const next = Math.max(0, Math.min(qty, available, MAX_PER_ITEM));
  if (next === 0) delete cart.lines[productId];
  else cart.lines[productId] = next;
}

export function clearCart() {
  for (const id of Object.keys(cart.lines)) delete cart.lines[id];
}
