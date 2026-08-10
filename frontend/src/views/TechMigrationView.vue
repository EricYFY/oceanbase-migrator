<template>
  <div style="max-width: 1200px; margin: 20px auto; padding: 0 20px;">
    <el-card shadow="hover">
      <template #header>
        <div style="display: flex; align-items: center; justify-content: space-between;">
          <div>
            <span style="font-size: 18px; font-weight: 600; color: #303133;">⚙️ 技术表迁移 (整表直连原样全量迁移)</span>
            <div style="font-size: 13px; color: #909399; margin-top: 4px;">
              适用于字典表、配置表等全量表原样复制，无需预迁移及客户过滤，直接同步目标库
            </div>
          </div>
          <el-button size="small" @click="$router.push('/')">返回首页</el-button>
        </div>
      </template>

      <!-- 步骤1：选择源库技术表 -->
      <div style="margin-bottom: 25px;">
        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 15px; flex-wrap: wrap; gap: 10px;">
          <div style="display: flex; align-items: center; gap: 15px;">
            <span style="font-weight: 600; color: #303133;">1. 选择需要校验与迁移的源表：</span>
            <el-input
              v-model="searchKeyword"
              placeholder="搜索表名..."
              clearable
              prefix-icon="Search"
              style="width: 240px;"
            />
          </div>
          <div style="display: flex; gap: 10px; align-items: center;">
            <span style="font-size: 14px; color: #606266;">已勾选: <strong style="color: #409EFF;">{{ selectedTables.length }}</strong> 张表</span>
            <el-button type="primary" :disabled="selectedTables.length === 0" :loading="verifying" @click="verifySelectedTables">
              🔍 确认校验选中的 {{ selectedTables.length }} 张表
            </el-button>
          </div>
        </div>

        <el-table
          ref="tableRef"
          :data="filteredSourceTables"
          border
          style="width: 100%;"
          max-height="350"
          v-loading="loadingSourceTables"
          @selection-change="handleSelectionChange"
        >
          <el-table-column type="selection" width="55" align="center" />
          <el-table-column type="index" label="序号" width="70" align="center" />
          <el-table-column prop="name" label="源表名称" show-overflow-tooltip style="font-family: monospace;" />
          <el-table-column label="表类型 / 备注" width="200">
            <template #default>
              <el-tag type="info" size="small">基础/技术数据表</el-tag>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <!-- 步骤2：校验结果与数据迁移区 -->
      <el-divider content-position="left" v-if="checkResults.length > 0">
        <span style="font-weight: 600; color: #303133; font-size: 16px;">2. 目标库一致性校验与迁移结果</span>
      </el-divider>

      <div v-if="checkResults.length > 0">
        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 15px;">
          <div style="display: flex; gap: 15px; font-size: 14px;">
            <span>完全一致: <el-tag type="success" size="small">{{ matchCount }}</el-tag></span>
            <span>数据存在差异: <el-tag type="warning" size="small">{{ diffCount }}</el-tag></span>
            <span>目标表缺失: <el-tag type="danger" size="small">{{ missingCount }}</el-tag></span>
          </div>
          <el-button
            v-if="missingCount > 0 || diffCount > 0"
            type="success"
            :loading="batchMigrating"
            @click="migrateBatchAllNeed"
          >
            🚀 一键全量迁移所有未匹配表 (共 {{ missingCount + diffCount }} 张)
          </el-button>
        </div>

        <el-table :data="checkResults" border style="width: 100%;">
          <el-table-column prop="tableName" label="表名称" min-width="180" show-overflow-tooltip style="font-family: monospace; font-weight: 600;" />
          <el-table-column prop="pkColumn" label="匹配主键" min-width="220" show-overflow-tooltip align="center">
            <template #default="{ row }">
              <span v-if="!row.pkColumn || row.pkColumn === '(无显式主键)' || row.pkColumn === '(无主键)'" style="color: #909399; font-size: 12px;">(无显式主键)</span>
              <div v-else style="display: flex; flex-wrap: wrap; gap: 4px; justify-content: center; align-items: center;">
                <el-tag v-for="(col, idx) in row.pkColumn.split(' + ')" :key="idx" size="small" type="info" effect="plain" style="font-family: monospace; font-weight: 600;">
                  {{ col }}
                </el-tag>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="sourceCount" label="源库数据量" width="120" align="center">
            <template #default="{ row }">
              {{ row.sourceCount }} 条
            </template>
          </el-table-column>
          <el-table-column prop="targetCount" label="目标库数据量" width="130" align="center">
            <template #default="{ row }">
              <span v-if="!row.exists" style="color: #F56C6C; font-style: italic;">未创建</span>
              <span v-else>{{ row.targetCount }} 条</span>
            </template>
          </el-table-column>
          <el-table-column prop="status" label="目标库状态" width="160" align="center">
            <template #default="{ row }">
              <el-tag v-if="row.status === 'MATCH'" type="success" effect="dark">
                ✓ 数据完全一致
              </el-tag>
              <el-tag v-else-if="row.status === 'DIFF'" type="warning" effect="dark">
                ⚠️ 数据存在差异
              </el-tag>
              <el-tag v-else-if="row.status === 'MISSING'" type="danger" effect="dark">
                ❌ 目标表缺失
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="对比结论与提示" min-width="220">
            <template #default="{ row }">
              <span v-if="row.status === 'MATCH'" style="color: #67C23A; font-size: 13px;">
                目标表存在，且全量数据行与内容完全一致
              </span>
              <span v-else-if="row.status === 'DIFF'" style="color: #E6A23C; font-size: 13px;">
                两库表数据量或具体行字段数据不一致 (差异行数: {{ row.diffRows?.length || 0 }})
              </span>
              <span v-else-if="row.status === 'MISSING'" style="color: #F56C6C; font-size: 13px;">
                目标库尚未创建该表
              </span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="310" fixed="right" align="center">
            <template #default="{ row }">
              <!-- 目标表缺失 -->
              <template v-if="row.status === 'MISSING'">
                <el-button
                  type="primary"
                  size="small"
                  :loading="migratingTable === row.tableName"
                  @click="migrateSingleTable(row.tableName)"
                >
                  全量迁移
                </el-button>
                <el-button
                  type="primary"
                  plain
                  size="small"
                  :loading="creatingTableOnlyName === row.tableName"
                  @click="createTableOnly(row.tableName)"
                >
                  只建表，不迁移
                </el-button>
              </template>

              <!-- 数据一致 -->
              <template v-else-if="row.status === 'MATCH'">
                <el-button
                  type="info"
                  plain
                  size="small"
                  :loading="migratingTable === row.tableName"
                  @click="confirmReMigrate(row.tableName)"
                >
                  重新全量覆盖
                </el-button>
                <el-button
                  type="warning"
                  plain
                  size="small"
                  :loading="creatingTableOnlyName === row.tableName"
                  @click="confirmCreateTableOnly(row.tableName)"
                >
                  只建表，不迁移
                </el-button>
              </template>

              <!-- 数据存在差异 -->
              <template v-else-if="row.status === 'DIFF'">
                <el-button
                  type="warning"
                  size="small"
                  @click="openDiffModal(row)"
                >
                  查看不一致数据
                </el-button>
                <el-button
                  type="danger"
                  size="small"
                  :loading="migratingTable === row.tableName"
                  @click="migrateSingleTable(row.tableName)"
                >
                  全量覆盖迁移
                </el-button>
                <el-button
                  type="warning"
                  plain
                  size="small"
                  :loading="creatingTableOnlyName === row.tableName"
                  @click="confirmCreateTableOnly(row.tableName)"
                >
                  只建表，不迁移
                </el-button>
              </template>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </el-card>

    <!-- 差异数据对比查看弹窗 -->
    <el-dialog
      v-model="showDiffModal"
      :title="`不一致数据比对明细：[${currentDiffRow?.tableName}]`"
      width="900px"
      append-to-body
      :close-on-click-modal="false"
    >
      <div v-if="currentDiffRow">
        <el-alert
          :title="`表 [${currentDiffRow.tableName}] 存在 ${currentDiffRow.diffRows?.length || 0} 处数据不一致情况。可通过全量覆盖迁移将源库最新数据一次性同步至目标库。`"
          type="warning"
          show-icon
          style="margin-bottom: 15px;"
          :closable="false"
        />

        <el-table :data="currentDiffRow.diffRows" border max-height="450" style="width: 100%;">
          <el-table-column prop="pk" label="主键 / 标识" width="130" align="center" />
          <el-table-column prop="diffType" label="差异类型" width="140" align="center">
            <template #default="{ row }">
              <el-tag v-if="row.diffType === 'SOURCE_ONLY'" type="danger">源库有 / 目标库无</el-tag>
              <el-tag v-else-if="row.diffType === 'TARGET_ONLY'" type="info">源库无 / 目标库有</el-tag>
              <el-tag v-else-if="row.diffType === 'VALUE_DIFF'" type="warning">字段数值不匹配</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="源库数据内容 (JSON)">
            <template #default="{ row }">
              <pre v-if="row.sourceData" style="margin: 0; font-size: 12px; white-space: pre-wrap; max-height: 120px; overflow-y: auto;">{{ JSON.stringify(row.sourceData, null, 2) }}</pre>
              <span v-else style="color: #909399;">(无数据)</span>
            </template>
          </el-table-column>
          <el-table-column label="目标库数据内容 (JSON)">
            <template #default="{ row }">
              <pre v-if="row.targetData" style="margin: 0; font-size: 12px; white-space: pre-wrap; max-height: 120px; overflow-y: auto;">{{ JSON.stringify(row.targetData, null, 2) }}</pre>
              <span v-else style="color: #909399;">(无数据)</span>
            </template>
          </el-table-column>
        </el-table>
      </div>
      <template #footer>
        <el-button @click="showDiffModal = false">关 闭</el-button>
        <el-button
          v-if="currentDiffRow"
          type="primary"
          :loading="migratingTable === currentDiffRow.tableName"
          @click="migrateSingleTableFromModal"
        >
          全量覆盖迁移该表
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import axios from 'axios'

const API_BASE = '/oceanbase-migrator/api/tech-migration'

const loadingSourceTables = ref(false)
const sourceTables = ref([])
const searchKeyword = ref('')
const selectedTables = ref([])

const verifying = ref(false)
const checkResults = ref([])
const migratingTable = ref('')
const creatingTableOnlyName = ref('')
const batchMigrating = ref(false)

const showDiffModal = ref(false)
const currentDiffRow = ref(null)

const filteredSourceTables = computed(() => {
  if (!searchKeyword.value) return sourceTables.value
  const kw = searchKeyword.value.toLowerCase()
  return sourceTables.value.filter(t => t.name.toLowerCase().includes(kw))
})

const matchCount = computed(() => checkResults.value.filter(r => r.status === 'MATCH').length)
const diffCount = computed(() => checkResults.value.filter(r => r.status === 'DIFF').length)
const missingCount = computed(() => checkResults.value.filter(r => r.status === 'MISSING').length)

const fetchSourceTables = async () => {
  loadingSourceTables.value = true
  try {
    const res = await axios.get(`${API_BASE}/tables`)
    if (res.data.code === 200) {
      sourceTables.value = (res.data.data || []).map(name => ({ name }))
    } else {
      ElMessage.error(res.data.message || '获取源库表失败')
    }
  } catch (e) {
    ElMessage.error('获取源库表列表请求异常')
  } finally {
    loadingSourceTables.value = false
  }
}

onMounted(() => {
  fetchSourceTables()
})

const handleSelectionChange = (val) => {
  selectedTables.value = val.map(item => item.name)
}

const verifySelectedTables = async () => {
  if (selectedTables.value.length === 0) {
    ElMessage.warning('请先勾选需要校验的技术表')
    return
  }
  verifying.value = true
  try {
    const res = await axios.post(`${API_BASE}/verify-tables`, selectedTables.value)
    if (res.data.code === 200) {
      checkResults.value = res.data.data || []
      ElMessage.success('目标库一致性校验完成！')
    } else {
      ElMessage.error(res.data.message || '校验失败')
    }
  } catch (e) {
    ElMessage.error('校验请求失败')
  } finally {
    verifying.value = false
  }
}

const migrateSingleTable = async (tableName) => {
  migratingTable.value = tableName
  try {
    const res = await axios.post(`${API_BASE}/migrate-table?tableName=${tableName}`)
    if (res.data.code === 200) {
      ElMessage.success(`表 [${tableName}] 全量迁移成功！共写入 ${res.data.data.totalCopied} 条数据`)
      // 重新校验该表
      const singleRes = await axios.post(`${API_BASE}/verify-tables`, [tableName])
      if (singleRes.data.code === 200 && singleRes.data.data.length > 0) {
        const idx = checkResults.value.findIndex(r => r.tableName === tableName)
        if (idx !== -1) {
          checkResults.value[idx] = singleRes.data.data[0]
        }
      }
    } else {
      ElMessage.error(res.data.message || '迁移失败')
    }
  } catch (e) {
    ElMessage.error('迁移请求异常')
  } finally {
    migratingTable.value = ''
  }
}

const confirmReMigrate = (tableName) => {
  ElMessageBox.confirm(`表 [${tableName}] 当前与目标库一致，确定要重新覆盖全量迁移吗？`, '提示', {
    confirmButtonText: '确定覆盖',
    cancelButtonText: '取消',
    type: 'warning'
  }).then(() => {
    migrateSingleTable(tableName)
  }).catch(() => {})
}

const migrateBatchAllNeed = async () => {
  const needTables = checkResults.value
    .filter(r => r.status === 'MISSING' || r.status === 'DIFF')
    .map(r => r.tableName)

  if (needTables.length === 0) {
    ElMessage.info('没有需要迁移的表')
    return
  }

  ElMessageBox.confirm(`确定要全量迁移以下 ${needTables.length} 张未匹配技术表吗？\n${needTables.join(', ')}`, '一键迁移确认', {
    confirmButtonText: '立即迁移',
    cancelButtonText: '取消',
    type: 'primary'
  }).then(async () => {
    batchMigrating.value = true
    try {
      const res = await axios.post(`${API_BASE}/migrate-tables-batch`, needTables)
      if (res.data.code === 200) {
        ElMessage.success(`批量全量迁移成功！已完成 ${res.data.data.length} 张表`)
        // 重新校验所有选中的表
        verifySelectedTables()
      } else {
        ElMessage.error(res.data.message || '批量迁移失败')
      }
    } catch (e) {
      ElMessage.error('批量迁移异常')
    } finally {
      batchMigrating.value = false
    }
  }).catch(() => {})
}

const openDiffModal = (row) => {
  currentDiffRow.value = row
  showDiffModal.value = true
}

const createTableOnly = async (tableName) => {
  creatingTableOnlyName.value = tableName
  try {
    const res = await axios.post(`${API_BASE}/create-table-only?tableName=${tableName}`)
    if (res.data.code === 200) {
      ElMessage.success(`表 [${tableName}] 已在目标库成功创建表结构（空表）！`)
      // 重新校验该表状态
      const singleRes = await axios.post(`${API_BASE}/verify-tables`, [tableName])
      if (singleRes.data.code === 200 && singleRes.data.data.length > 0) {
        const idx = checkResults.value.findIndex(r => r.tableName === tableName)
        if (idx !== -1) {
          checkResults.value[idx] = singleRes.data.data[0]
        }
      }
    } else {
      ElMessage.error(res.data.message || '建表失败')
    }
  } catch (e) {
    ElMessage.error('建表请求异常')
  } finally {
    creatingTableOnlyName.value = ''
  }
}

const confirmCreateTableOnly = (tableName) => {
  ElMessageBox.confirm(`确定要在目标库重新创建表 [${tableName}] 的空表结构吗？（注：若目标库已存在该表，表内已有数据将被清空）`, '只建表确认', {
    confirmButtonText: '确定建表',
    cancelButtonText: '取消',
    type: 'warning'
  }).then(() => {
    createTableOnly(tableName)
  }).catch(() => {})
}

const migrateSingleTableFromModal = async () => {
  if (!currentDiffRow.value) return
  const tableName = currentDiffRow.value.tableName
  await migrateSingleTable(tableName)
  showDiffModal.value = false
}
</script>
