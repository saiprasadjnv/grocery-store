import { reactive } from 'vue';
import { api } from '../services/api';

// The catalog is small, so the storefront loads it once and filters in the browser.
export const catalog = reactive({ items: [], loading: false, loaded: false, error: '' });

export async function loadCatalog(force = false) {
  if (catalog.loading || (catalog.loaded && !force)) return;
  catalog.loading = true;
  catalog.error = '';
  try {
    catalog.items = (await api('/products')).items;
    catalog.loaded = true;
  } catch (e) {
    catalog.error = e.message;
  } finally {
    catalog.loading = false;
  }
}
