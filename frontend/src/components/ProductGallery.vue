<script setup>
// A product's pictures, side by side in a strip the shopper scrolls through: swipe on a phone,
// use the arrows or the arrow keys elsewhere. They appear in the order the admin chose.
import { onMounted, onUnmounted, ref } from 'vue';

const props = defineProps({
  /** Picture addresses, in display order. */
  pictures: { type: Array, required: true },
  alt: { type: String, required: true },
  /** Which picture to show first (0 is the first). */
  start: { type: Number, default: 0 },
});
defineEmits(['open']);

const strip = ref(null);
const index = ref(0);

// While an arrow's smooth scroll is on its way, the strip passes over other pictures; the counter
// should already show where it is heading, so scroll positions are ignored until it arrives.
let heading = null;
let arrival;

function go(to, behavior = 'smooth') {
  const i = Math.max(0, Math.min(props.pictures.length - 1, to));
  index.value = i;
  heading = i;
  clearTimeout(arrival);
  arrival = setTimeout(() => (heading = null), 700);
  const el = strip.value;
  el?.scrollTo?.({ left: i * el.clientWidth, behavior });
}

// A swipe moves the strip directly: keep the counter and arrows in step with it.
function onScroll() {
  const el = strip.value;
  if (!el?.clientWidth) return;
  const at = Math.round(el.scrollLeft / el.clientWidth);
  if (heading === null) index.value = at;
  else if (at === heading) heading = null;
}

onMounted(() => {
  if (props.start) go(props.start, 'auto');
});
onUnmounted(() => clearTimeout(arrival));
</script>

<template>
  <div class="gallery">
    <div
      ref="strip"
      class="gallery-strip"
      :tabindex="pictures.length > 1 ? 0 : undefined"
      @scroll.passive="onScroll"
      @keydown.left.prevent="go(index - 1)"
      @keydown.right.prevent="go(index + 1)"
    >
      <img
        v-for="(src, i) in pictures"
        :key="src"
        :src="src"
        :alt="pictures.length > 1 ? `${alt}, picture ${i + 1} of ${pictures.length}` : alt"
        loading="lazy"
        decoding="async"
        draggable="false"
        @click="$emit('open', i)"
      />
    </div>
    <template v-if="pictures.length > 1">
      <button type="button" class="gallery-nav prev" aria-label="Previous picture" :disabled="index === 0" @click="go(index - 1)">‹</button>
      <button type="button" class="gallery-nav next" aria-label="Next picture" :disabled="index === pictures.length - 1" @click="go(index + 1)">›</button>
      <span class="gallery-count">{{ index + 1 }} / {{ pictures.length }}</span>
    </template>
  </div>
</template>
