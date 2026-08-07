import { createRouter, createWebHistory } from 'vue-router'
import HomeView from '../views/HomeView.vue'
import BusinessMigrationView from '../views/BusinessMigrationView.vue'
import TechMigrationView from '../views/TechMigrationView.vue'

const routes = [
  {
    path: '/',
    name: 'Home',
    component: HomeView
  },
  {
    path: '/business-migration',
    name: 'BusinessMigration',
    component: BusinessMigrationView
  },
  {
    path: '/tech-migration',
    name: 'TechMigration',
    component: TechMigrationView
  }
]

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes
})

export default router
