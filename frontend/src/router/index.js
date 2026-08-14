import { createRouter, createWebHistory } from 'vue-router'
import HomeView from '../views/HomeView.vue'
import BusinessMigrationView from '../views/BusinessMigrationView.vue'
import TechMigrationView from '../views/TechMigrationView.vue'
import VerifyMigrationView from '../views/VerifyMigrationView.vue'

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
  },
  {
    path: '/verify-migration',
    name: 'VerifyMigration',
    component: VerifyMigrationView
  }
]

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes
})

export default router
