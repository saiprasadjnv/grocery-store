// The admin screens: a separate page at /admin, with its own bundle. The shop does not link to it.
import { createApp } from 'vue';
import AdminApp from './AdminApp.vue';
import './styles.css';

createApp(AdminApp).mount('#app');
