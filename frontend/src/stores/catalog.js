import { reactive } from 'vue';
import { api } from '../services/api';

// The catalog is small, so the storefront loads it once and filters in the browser.
export const catalog = reactive({ items: [], pictureBase: '', loading: false, loaded: false, error: '' });

export async function loadCatalog(force = false) {
  if (catalog.loading || (catalog.loaded && !force)) return;
  catalog.loading = true;
  catalog.error = '';
  try {
    const data = await api('/products');
    catalog.items = data.items;
    catalog.pictureBase = data.pictureBase || '';
    catalog.loaded = true;
  } catch (e) {
    catalog.error = e.message;
  } finally {
    catalog.loading = false;
  }
}

/** The addresses of a product's uploaded pictures, in the order the admin chose. */
export function picturesOf(product, base = catalog.pictureBase) {
  return (product.pictures || []).map((fileName) => `${base}/${fileName}`);
}
