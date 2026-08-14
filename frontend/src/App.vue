<template>
  <div class="app-container">
    <el-container>
      <el-header height="auto" class="header" style="background-color: #fff; border-bottom: 1px solid #e6e6e6; padding: 15px 30px;">
        <div style="display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 15px;">
          <!-- Header Title & Nav Links -->
          <div style="display: flex; align-items: center; gap: 30px;">
            <div @click="$router.push('/')" style="cursor: pointer; display: flex; align-items: center; gap: 10px;">
              <span style="font-size: 22px; font-weight: 700; color: #409EFF; letter-spacing: -0.5px;">OceanBase Data Migrator</span>
            </div>
            <div style="display: flex; gap: 8px;">
              <el-button
                :type="$route.path === '/' ? 'primary' : ''"
                :text="$route.path !== '/'"
                @click="$router.push('/')"
              >
                🏠 首页
              </el-button>
              <el-button
                :type="$route.path === '/business-migration' ? 'primary' : ''"
                :text="$route.path !== '/business-migration'"
                @click="$router.push('/business-migration')"
              >
                📋 业务表迁移
              </el-button>
              <el-button
                :type="$route.path === '/tech-migration' ? 'primary' : ''"
                :text="$route.path !== '/tech-migration'"
                @click="$router.push('/tech-migration')"
              >
                ⚙️ 技术表迁移
              </el-button>
              <el-button
                :type="$route.path === '/verify-migration' ? 'primary' : ''"
                :text="$route.path !== '/verify-migration'"
                @click="$router.push('/verify-migration')"
              >
                🔍 校验迁移结果
              </el-button>
            </div>
          </div>

          <!-- Header Right: Environment Selector & Manager -->
          <div style="display: flex; align-items: center; gap: 12px;">
            <span style="font-size: 14px; color: #606266; font-weight: 500;">当前环境:</span>
            <el-select v-model="currentEnv" placeholder="请选择环境" @change="onEnvChange" style="width: 180px;">
              <el-option v-for="env in envList" :key="env.envId" :label="`${env.envName} (${env.envId})`" :value="env.envId" />
            </el-select>
            <el-button type="primary" plain @click="openEnvManager">⚙️ 环境管理</el-button>
          </div>
        </div>

        <!-- Database URLs Bar -->
        <div style="font-size: 13px; color: #606266; margin-top: 12px; display: flex; gap: 20px; flex-wrap: wrap;">
          <div v-if="dbUrls.source">
            <el-tag size="small">源库</el-tag> <span style="font-family: monospace; color: #303133;">{{ dbUrls.source }}</span>
          </div>
          <div v-if="dbUrls.target">
            <el-tag size="small" type="success">目标库</el-tag> <span style="font-family: monospace; color: #303133;">{{ dbUrls.target }}</span>
          </div>
        </div>
      </el-header>

      <el-main class="main-content" style="background-color: #f5f7fa; min-height: calc(100vh - 110px); padding-bottom: 40px;">
        <router-view />
      </el-main>
    </el-container>

    <EnvManagerDialog ref="envManagerRef" @env-updated="onEnvListUpdated" />
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import axios from 'axios'
import EnvManagerDialog from './components/EnvManagerDialog.vue'

const envManagerRef = ref(null)
const currentEnv = ref(localStorage.getItem('X-Env-ID') || 'DEFAULT')
const envList = ref([])
const dbUrls = ref({ source: '', target: '' })

const openEnvManager = () => {
  if (envManagerRef.value) {
    envManagerRef.value.open()
  }
}

const onEnvListUpdated = (list) => {
  envList.value = list
  if (list.length > 0 && !list.find(e => e.envId === currentEnv.value)) {
    currentEnv.value = list[0].envId
    localStorage.setItem('X-Env-ID', currentEnv.value)
  }
}

const onEnvChange = (val) => {
  localStorage.setItem('X-Env-ID', val)
  currentEnv.value = val
  fetchDbUrls()
  window.location.reload()
}

const fetchDbUrls = async () => {
  try {
    const res = await axios.get('/oceanbase-migrator/api/migration/db-urls')
    if (res.data.code === 200) {
      dbUrls.value = res.data.data
    }
  } catch (e) {
    console.error('Failed to fetch DB URLs')
  }
}

const fetchEnvs = async () => {
  try {
    const res = await axios.get('/oceanbase-migrator/api/env/list')
    if (res.data.code === 200) {
      onEnvListUpdated(res.data.data || [])
    }
  } catch (e) {
    console.error('Failed to fetch environment list')
  }
}

onMounted(() => {
  fetchEnvs()
  fetchDbUrls()
})
</script>

<style>
body {
  margin: 0;
  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif;
  background-color: #f5f7fa;
}
</style>
