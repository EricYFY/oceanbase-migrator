<template>
  <div style="max-width: 1250px; margin: 20px auto; padding: 0 20px;">
    <el-card shadow="hover">
      <template #header>
        <div style="display: flex; align-items: center; justify-content: space-between;">
          <div>
            <span style="font-size: 18px; font-weight: 600; color: #303133;">⚙️ 技术表管理 (直连迁移 & 目标库 SQL 导出)</span>
            <div style="font-size: 13px; color: #909399; margin-top: 4px;">
              支持字典表、配置表等技术数据的整表直连迁移，以及扫描目标库分别导出 DDL 建表脚本与 DML 数据插入脚本
            </div>
          </div>
          <el-button size="small" @click="$router.push('/')">返回首页</el-button>
        </div>
      </template>

      <!-- 顶部模式切换 Tab -->
      <el-tabs v-model="activeTab" type="border-card" style="margin-bottom: 20px;" @tab-change="onTabChange">
        <!-- 选项卡 1：直连迁移 -->
        <el-tab-pane label="🚀 1. 技术表直连迁移 (源库 → 目标库)" name="MIGRATE">
          <!-- 步骤1：选择源库技术表 -->
          <div style="margin-bottom: 25px;">
            <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 15px; flex-wrap: wrap; gap: 10px;">
              <div style="display: flex; align-items: center; gap: 15px;">
                <span style="font-weight: 600; color: #303133;">选择需要校验与迁移的源表：</span>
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
              <el-table-column prop="name" label="源表名称" show-overflow-tooltip style="font-family: monospace; font-weight: 600;" />
              <el-table-column label="表类型 / 备注" width="200">
                <template #default>
                  <el-tag type="info" size="small">基础/技术数据表</el-tag>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <!-- 步骤2：校验结果与数据迁移区 -->
          <el-divider content-position="left" v-if="checkResults.length > 0">
            <span style="font-weight: 600; color: #303133; font-size: 16px;">目标库一致性校验与迁移结果</span>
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
        </el-tab-pane>

        <!-- 选项卡 2：导出目标库 SQL -->
        <el-tab-pane label="📤 2. 导出目标库建表与数据 SQL (DDL / DML)" name="EXPORT_SQL">
          <div style="background-color: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 14px 18px; margin-bottom: 18px;">
            <div style="font-weight: 600; color: #334155; font-size: 14px; margin-bottom: 4px;">
              💡 目标库 SQL 独立导出说明：
            </div>
            <div style="font-size: 13px; color: #64748b; line-height: 1.6;">
              1. 勾选需要导出的目标表后，可通过 <strong>【📄 导出 DDL】</strong> 快速生成建表定义语句 <code>ddl.sql</code>（包含 DROP + CREATE）；<br />
              2. 通过 <strong>【📝 导出 DML】</strong> 提取数据插入语句：数据量 ≤ 1000 条的表合并存入 <code>dml.sql</code>，<strong>数据量 &gt; 1000 条的表自动独立生成 <code>dml_[tableName].sql</code></strong>，支持 ZIP 打包或单文件下载。
            </div>
          </div>

          <!-- 工具栏 -->
          <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 15px; flex-wrap: wrap; gap: 10px;">
            <div style="display: flex; align-items: center; gap: 12px;">
              <el-input
                v-model="targetSearchKeyword"
                placeholder="搜索目标库表名..."
                clearable
                prefix-icon="Search"
                style="width: 240px;"
              />
              <el-button size="small" @click="selectAllTargetTables">全选所有表</el-button>
              <el-button size="small" @click="clearSelectedTargetTables">清空已选</el-button>
              <el-button size="small" icon="Refresh" @click="fetchTargetTables">刷新扫描</el-button>
            </div>
            <div style="display: flex; gap: 12px; align-items: center;">
              <span style="font-size: 14px; color: #606266;">
                已勾选: <strong style="color: #409EFF; font-size: 16px;">{{ selectedTargetTables.length }}</strong> / {{ targetTables.length }} 张表
              </span>
              <!-- 两个独立操作按钮 -->
              <el-button
                type="primary"
                size="large"
                :disabled="selectedTargetTables.length === 0"
                :loading="loadingDdl"
                @click="openDdlModal"
              >
                📄 导出 DDL 建表脚本
              </el-button>
              <el-button
                type="success"
                size="large"
                :disabled="selectedTargetTables.length === 0"
                :loading="loadingDml"
                @click="openDmlModal"
              >
                📝 导出 DML 数据脚本
              </el-button>
            </div>
          </div>

          <!-- 目标库表清单表格 -->
          <el-table
            ref="targetTableRef"
            :data="filteredTargetTables"
            border
            style="width: 100%;"
            max-height="450"
            v-loading="loadingTargetTables"
            @selection-change="handleTargetSelectionChange"
          >
            <el-table-column type="selection" width="55" align="center" />
            <el-table-column type="index" label="序号" width="70" align="center" />
            <el-table-column prop="name" label="目标库表名称" min-width="240" style="font-family: monospace; font-weight: 600;">
              <template #default="{ row }">
                <span style="font-family: monospace; font-weight: 600; font-size: 14px;">{{ row.name }}</span>
              </template>
            </el-table-column>
            <el-table-column label="归属数据库" width="200" align="center">
              <template #default>
                <el-tag size="small" type="success">目标库 (OceanBase)</el-tag>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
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

    <!-- 弹窗 1：导出 DDL 弹窗 -->
    <el-dialog
      v-model="showDdlModal"
      title="📄 导出目标库 DDL 建表脚本"
      width="880px"
      append-to-body
      :close-on-click-modal="false"
    >
      <div v-if="ddlData">
        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px;">
          <div style="font-size: 14px; color: #334155;">
            已为选中的 <strong style="color: #2563eb;">{{ ddlData.totalTables }}</strong> 张数据表生成完整建表脚本（含 DROP 与 CREATE 语句）
          </div>
          <div style="display: flex; gap: 8px;">
            <el-button size="small" @click="copyText(ddlData.ddlContent)">📋 复制 DDL 脚本</el-button>
            <el-button type="primary" size="small" :loading="downloadingDdl" @click="downloadDdlFile">⬇️ 下载 ddl.sql 文件</el-button>
          </div>
        </div>
        <pre style="margin: 0; padding: 14px; background: #1e1e1e; color: #d4d4d4; border-radius: 8px; font-size: 13px; max-height: 480px; overflow-y: auto; line-height: 1.5;">{{ ddlData.ddlContent }}</pre>
      </div>
      <template #footer>
        <el-button @click="showDdlModal = false">关 闭</el-button>
        <el-button type="primary" :loading="downloadingDdl" @click="downloadDdlFile">
          ⬇️ 下载 ddl.sql 文件
        </el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 2：导出 DML 弹窗 -->
    <el-dialog
      v-model="showDmlModal"
      title="📝 导出目标库 DML 数据插入脚本"
      width="920px"
      append-to-body
      :close-on-click-modal="false"
    >
      <div v-if="dmlData">
        <!-- 统计信息卡片 -->
        <div style="display: flex; gap: 15px; margin-bottom: 20px; flex-wrap: wrap;">
          <div style="flex: 1; min-width: 150px; padding: 12px; background-color: #f8fafc; border-radius: 8px; text-align: center; border: 1px solid #e2e8f0;">
            <div style="font-size: 12px; color: #64748b;">选中表总数</div>
            <div style="font-size: 20px; font-weight: bold; color: #1e293b; margin-top: 4px;">{{ dmlData.totalTables }} 张</div>
          </div>
          <div style="flex: 1; min-width: 150px; padding: 12px; background-color: #f0fdf4; border-radius: 8px; text-align: center; border: 1px solid #dcfce7;">
            <div style="font-size: 12px; color: #16a34a;">数据总记录数</div>
            <div style="font-size: 20px; font-weight: bold; color: #16a34a; margin-top: 4px;">{{ dmlData.totalRecords }} 条</div>
          </div>
          <div style="flex: 1; min-width: 150px; padding: 12px; background-color: #eff6ff; border-radius: 8px; text-align: center; border: 1px solid #dbeafe;">
            <div style="font-size: 12px; color: #2563eb;">生成 DML 文件数</div>
            <div style="font-size: 20px; font-weight: bold; color: #2563eb; margin-top: 4px;">{{ (dmlData.fileList || []).length }} 个</div>
          </div>
          <div style="display: flex; align-items: center;">
            <el-button type="success" size="large" :loading="downloadingDmlZip" @click="downloadDmlZip">
              📦 一键打包下载全部 DML 文件 (ZIP)
            </el-button>
          </div>
        </div>

        <!-- 生成文件清单表格 -->
        <div style="font-weight: 600; color: #334155; margin-bottom: 10px; font-size: 14px;">
          📁 DML 文件清单与单独下载：
        </div>
        <el-table :data="dmlData.fileList" border style="width: 100%; margin-bottom: 20px;">
          <el-table-column prop="fileName" label="文件名" width="230" style="font-family: monospace; font-weight: 600;">
            <template #default="{ row }">
              <span style="font-family: monospace; font-weight: 600; font-size: 14px; color: #16a34a;">{{ row.fileName }}</span>
            </template>
          </el-table-column>
          <el-table-column label="文件类型" width="170" align="center">
            <template #default="{ row }">
              <el-tag v-if="row.type === 'DML_COMMON'" type="success">DML 常规表 (≤1000条)</el-tag>
              <el-tag v-else type="warning" effect="dark">DML 独立大表 (&gt;1000条)</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="description" label="内容说明" min-width="260" />
          <el-table-column label="操作" width="130" align="center">
            <template #default="{ row }">
              <el-button size="small" type="primary" plain @click="downloadSingleFile(row.fileName)">
                ⬇️ 下载单文件
              </el-button>
            </template>
          </el-table-column>
        </el-table>

        <!-- 脚本实时预览 -->
        <el-collapse v-model="activeDmlCollapse">
          <el-collapse-item title="🔍 展开查看 DML 数据插入语句样本预览" name="preview">
            <div style="display: flex; justify-content: flex-end; margin-bottom: 6px;">
              <el-button size="small" @click="copyText(dmlData.dmlSamplePreview)">📋 复制 DML 样本</el-button>
            </div>
            <pre style="margin: 0; padding: 12px; background: #1e1e1e; color: #d4d4d4; border-radius: 6px; font-size: 12px; max-height: 260px; overflow-y: auto;">{{ dmlData.dmlSamplePreview }}</pre>
          </el-collapse-item>
        </el-collapse>
      </div>
      <template #footer>
        <el-button @click="showDmlModal = false">关 闭</el-button>
        <el-button type="success" :loading="downloadingDmlZip" @click="downloadDmlZip">
          📦 打包下载 DML 压缩包 (ZIP)
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh } from '@element-plus/icons-vue'
import axios from 'axios'

const API_BASE = '/oceanbase-migrator/api/tech-migration'

const activeTab = ref('MIGRATE')

// 选项卡 1：直连迁移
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

// 选项卡 2：导出目标库 SQL
const targetTableRef = ref(null)
const loadingTargetTables = ref(false)
const targetTables = ref([])
const targetSearchKeyword = ref('')
const selectedTargetTables = ref([])

// DDL 独立导出弹窗
const loadingDdl = ref(false)
const showDdlModal = ref(false)
const ddlData = ref(null)
const downloadingDdl = ref(false)

// DML 独立导出弹窗
const loadingDml = ref(false)
const showDmlModal = ref(false)
const dmlData = ref(null)
const downloadingDmlZip = ref(false)
const activeDmlCollapse = ref(['preview'])

const filteredSourceTables = computed(() => {
  if (!searchKeyword.value) return sourceTables.value
  const kw = searchKeyword.value.toLowerCase()
  return sourceTables.value.filter(t => t.name.toLowerCase().includes(kw))
})

const filteredTargetTables = computed(() => {
  if (!targetSearchKeyword.value) return targetTables.value
  const kw = targetSearchKeyword.value.toLowerCase()
  return targetTables.value.filter(t => t.name.toLowerCase().includes(kw))
})

const matchCount = computed(() => checkResults.value.filter(r => r.status === 'MATCH').length)
const diffCount = computed(() => checkResults.value.filter(r => r.status === 'DIFF').length)
const missingCount = computed(() => checkResults.value.filter(r => r.status === 'MISSING').length)

const onTabChange = (tabName) => {
  if (tabName === 'EXPORT_SQL' && targetTables.value.length === 0) {
    fetchTargetTables()
  }
}

// ------------------------------
// 源库表管理
// ------------------------------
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

// ------------------------------
// 目标库表管理与 SQL 导出
// ------------------------------
const fetchTargetTables = async () => {
  loadingTargetTables.value = true
  try {
    const res = await axios.get(`${API_BASE}/target-tables`)
    if (res.data.code === 200) {
      targetTables.value = (res.data.data || []).map(name => ({ name }))
      ElMessage.success(`成功扫描到目标库 ${targetTables.value.length} 张数据表`)
    } else {
      ElMessage.error(res.data.message || '获取目标库表失败')
    }
  } catch (e) {
    ElMessage.error('获取目标库表列表请求异常')
  } finally {
    loadingTargetTables.value = false
  }
}

const handleTargetSelectionChange = (val) => {
  selectedTargetTables.value = val.map(item => item.name)
}

const selectAllTargetTables = () => {
  if (targetTableRef.value) {
    targetTableRef.value.toggleAllSelection()
  }
}

const clearSelectedTargetTables = () => {
  if (targetTableRef.value) {
    targetTableRef.value.clearSelection()
  }
}

// --- 1. 导出 DDL ---
const openDdlModal = async () => {
  if (selectedTargetTables.value.length === 0) {
    ElMessage.warning('请至少勾选一张目标表')
    return
  }

  loadingDdl.value = true
  try {
    const res = await axios.post(`${API_BASE}/export-sql/ddl-preview`, selectedTargetTables.value)
    if (res.data.code === 200) {
      ddlData.value = res.data.data
      showDdlModal.value = true
    } else {
      ElMessage.error(res.data.message || '生成 DDL 预览失败')
    }
  } catch (e) {
    ElMessage.error('请求 DDL 预览异常: ' + e.message)
  } finally {
    loadingDdl.value = false
  }
}

const downloadDdlFile = async () => {
  if (!selectedTargetTables.value.length) return
  downloadingDdl.value = true
  try {
    const res = await axios.post(`${API_BASE}/export-sql/ddl`, selectedTargetTables.value, {
      responseType: 'blob'
    })
    const blob = new Blob([res.data], { type: 'text/plain;charset=utf-8' })
    const url = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = 'ddl.sql'
    link.click()
    window.URL.revokeObjectURL(url)
    ElMessage.success('ddl.sql 已开始下载！')
  } catch (e) {
    ElMessage.error('下载 ddl.sql 失败')
  } finally {
    downloadingDdl.value = false
  }
}

// --- 2. 导出 DML ---
const openDmlModal = async () => {
  if (selectedTargetTables.value.length === 0) {
    ElMessage.warning('请至少勾选一张目标表')
    return
  }

  loadingDml.value = true
  try {
    const res = await axios.post(`${API_BASE}/export-sql/dml-preview`, selectedTargetTables.value)
    if (res.data.code === 200) {
      dmlData.value = res.data.data
      showDmlModal.value = true
    } else {
      ElMessage.error(res.data.message || '生成 DML 规划失败')
    }
  } catch (e) {
    ElMessage.error('请求 DML 规划异常: ' + e.message)
  } finally {
    loadingDml.value = false
  }
}

const downloadDmlZip = async () => {
  if (!selectedTargetTables.value.length) return
  downloadingDmlZip.value = true
  try {
    const res = await axios.post(`${API_BASE}/export-sql/dml-zip`, selectedTargetTables.value, {
      responseType: 'blob'
    })
    const timeStr = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14)
    const fileName = `tech_tables_dml_${timeStr}.zip`
    const blob = new Blob([res.data], { type: 'application/zip' })
    const url = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = fileName
    link.click()
    window.URL.revokeObjectURL(url)
    ElMessage.success('DML 打包 ZIP 文件已开始下载！')
  } catch (e) {
    ElMessage.error('下载 DML ZIP 压缩包失败')
  } finally {
    downloadingDmlZip.value = false
  }
}

const downloadSingleFile = async (fileName) => {
  if (!selectedTargetTables.value.length) return
  try {
    const res = await axios.post(`${API_BASE}/export-sql/single?fileName=${encodeURIComponent(fileName)}`, selectedTargetTables.value, {
      responseType: 'blob'
    })
    const blob = new Blob([res.data], { type: 'text/plain;charset=utf-8' })
    const url = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = fileName
    link.click()
    window.URL.revokeObjectURL(url)
    ElMessage.success(`文件 [${fileName}] 已开始下载！`)
  } catch (e) {
    ElMessage.error(`下载文件 [${fileName}] 失败`)
  }
}

const copyText = async (text) => {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('代码已成功复制到剪贴板！')
  } catch (e) {
    ElMessage.info('复制失败，请手动选取复制')
  }
}

onMounted(() => {
  fetchSourceTables()
})
</script>

<style scoped>
pre {
  font-family: Menlo, Monaco, Consolas, "Courier New", monospace;
}
</style>
