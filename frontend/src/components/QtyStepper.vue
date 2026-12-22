<script setup>
import { MAX_PER_ITEM } from '../stores/cart';

defineProps({ qty: { type: Number, required: true }, max: { type: Number, default: MAX_PER_ITEM } });
defineEmits(['change']);
</script>

<template>
  <div class="stepper">
    <button type="button" aria-label="Remove one" @click="$emit('change', qty - 1)">−</button>
    <span aria-live="polite">{{ qty }}</span>
    <button type="button" aria-label="Add one" :disabled="qty >= Math.min(max, MAX_PER_ITEM)" @click="$emit('change', qty + 1)">+</button>
  </div>
</template>
