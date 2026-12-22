<script setup>
// The pictures of one product: upload, put in order, remove. Each change is saved straight away
// (it is not part of the product form's Save button).
import { computed, ref } from 'vue';
import { adminSignIn } from '../../services/adminAuth';
import { api } from '../../services/api';
import { preparePicture } from '../../utils/picture';

const MAX = 8; // the server's limit too (CatalogService.MAX_PICTURES)

const props = defineProps({
  /** The product being edited: its id, title and pictures (file names, in display order). */
  product: { type: Object, required: true },
  /** Where pictures are served from. */
  base: { type: String, required: true },
});
/** update: the product as the server now has it. reload: someone else changed it; fetch it again. */
const emit = defineEmits(['update', 'reload']);

const pictures = computed(() => props.product.pictures || []);
const busy = ref(''); // what is happening right now, in words; empty when idle
const error = ref('');
const chooser = ref(null);

async function upload(event) {
  let files = [...event.target.files];
  event.target.value = ''; // so choosing the same file again still counts as a change
  error.value = '';
  const room = MAX - pictures.value.length;
  if (files.length > room) {
    error.value = `A product can have ${MAX} pictures, so only the first ${room} of those ${files.length} ${room === 1 ? 'was' : 'were'} added.`;
    files = files.slice(0, room);
  }
  try {
    for (const [i, file] of files.entries()) {
      busy.value = files.length > 1 ? `Uploading ${i + 1} of ${files.length}…` : 'Uploading…';
      const data = await preparePicture(file);
      emit('update', await api(`/admin/products/${props.product.id}/pictures`, { method: 'POST', signIn: adminSignIn, body: { data } }));
    }
  } catch (e) {
    error.value = e.message;
  } finally {
    busy.value = '';
  }
}

/** Saves a new order. Pictures left out of it are removed. */
async function arrange(order, doing) {
  error.value = '';
  busy.value = doing;
  try {
    emit('update', await api(`/admin/products/${props.product.id}/pictures`, { method: 'PUT', signIn: adminSignIn, body: { pictures: order } }));
  } catch (e) {
    error.value = e.message;
    if (e.status === 409) emit('reload');
  } finally {
    busy.value = '';
  }
}

function move(from, by) {
  const order = [...pictures.value];
  const [fileName] = order.splice(from, 1);
  order.splice(from + by, 0, fileName);
  arrange(order, 'Saving the order…');
}

function remove(fileName) {
  if (!window.confirm('Remove this picture? It will no longer be shown in the shop.')) return;
  arrange(pictures.value.filter((name) => name !== fileName), 'Removing…');
}
</script>

<template>
  <section class="panel pictures">
    <h2>Pictures of {{ product.title }}</h2>
    <p class="muted small-text">
      Shoppers scroll through these in this order, starting with the first. Up to {{ MAX }} pictures. Changes here are
      saved straight away.
    </p>

    <ol v-if="pictures.length" class="picture-list">
      <li v-for="(fileName, i) in pictures" :key="fileName">
        <img :src="`${base}/${fileName}`" :alt="`Picture ${i + 1} of ${product.title}`" loading="lazy" />
        <div class="picture-tools">
          <span class="muted small-text">{{ i + 1 }}{{ i === 0 ? ' · shown first' : '' }}</span>
          <button type="button" class="link" :disabled="Boolean(busy) || i === 0" :aria-label="`Move picture ${i + 1} earlier`" @click="move(i, -1)">
            ← Earlier
          </button>
          <button
            type="button"
            class="link"
            :disabled="Boolean(busy) || i === pictures.length - 1"
            :aria-label="`Move picture ${i + 1} later`"
            @click="move(i, 1)"
          >
            Later →
          </button>
          <button type="button" class="link" :disabled="Boolean(busy)" :aria-label="`Remove picture ${i + 1}`" @click="remove(fileName)">
            Remove
          </button>
        </div>
      </li>
    </ol>
    <p v-else class="muted">No pictures yet. Until you add one, the shop shows the photo link or the emoji.</p>

    <p v-if="error" class="notice error">{{ error }}</p>
    <p class="actions">
      <button type="button" class="btn small" :disabled="Boolean(busy) || pictures.length >= MAX" @click="chooser.click()">Add pictures</button>
      <input ref="chooser" type="file" accept="image/*" multiple hidden @change="upload" />
      <span v-if="busy" class="muted" role="status">{{ busy }}</span>
      <span v-else-if="pictures.length >= MAX" class="muted">That's the most a product can have.</span>
    </p>
  </section>
</template>
