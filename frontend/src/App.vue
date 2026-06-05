<template>
  <div class="app-container">
    <el-container>
      <el-header height="auto" class="header">
        <h2>OceanBase Data Migration Tool</h2>
        <div style="font-size: 14px; color: #606266; margin-top: 10px; margin-bottom: 20px;">
          <div v-if="dbUrls.source"><el-tag size="small">源库</el-tag> <span style="font-family: monospace">{{ dbUrls.source }}</span></div>
          <div v-if="dbUrls.target" style="margin-top: 5px;"><el-tag size="small" type="success">目标库</el-tag> <span style="font-family: monospace">{{ dbUrls.target }}</span></div>
        </div>
      </el-header>
      <el-main class="main-content">
        <el-card class="box-card" shadow="hover">
          <el-steps :active="activeStep" align-center finish-status="success">
            <el-step title="导入客户" description="上传名单" />
            <el-step title="配置验证" description="源与目标表结构比对" />
            <el-step title="数据迁移" description="预迁移及校验" />
            <el-step title="正式迁移" description="完成迁移并清理" />
          </el-steps>
          
          <div class="step-content">
             <!-- Step 1: Upload -->
             <div v-if="activeStep === 0">
               <el-upload
                 class="upload-demo"
                 drag
                 action="/oceanbase-migrator/api/customer/upload"
                 :on-success="handleUploadSuccess"
                 :on-error="handleUploadError"
               >
                 <el-icon class="el-icon--upload"><upload-filled /></el-icon>
                 <div class="el-upload__text">
                   拖拽文件到这里，或 <em>点击上传</em>
                 </div>
                 <template #tip>
                   <div class="el-upload__tip">
                     支持 Excel/CSV 文件，第一列需为客户号 (CUST_NO)
                   </div>
                 </template>
               </el-upload>
               
               <div v-if="taskId" class="success-message">
                 <el-alert
                   :title="`导入成功，任务ID：${taskId}，共解析 ${totalCustomers} 位客户`"
                   type="success"
                   show-icon>
                 </el-alert>
                 
                 <el-table :data="customerList" border class="mt-4" style="width: 100%; max-width: 400px; margin: 20px auto;">
                   <el-table-column type="index" label="序号" width="80" align="center" />
                   <el-table-column prop="cust_no" label="客户号 (CUST_NO)" align="center" />
                 </el-table>
                 <el-pagination
                   v-if="totalCustomers > 0"
                   class="mt-4"
                   style="justify-content: center;"
                   v-model:current-page="currentPage"
                   v-model:page-size="pageSize"
                   :page-sizes="[10, 20, 50, 100]"
                   layout="total, sizes, prev, pager, next"
                   :total="totalCustomers"
                   @size-change="handleSizeChange"
                   @current-change="handleCurrentChange"
                 />

                 <el-button type="primary" class="mt-4" @click="nextStep">下一步：配置校验</el-button>
               </div>
             </div>
             
             <!-- Step 2: Schema Diff -->
             <div v-if="activeStep === 1">
               <el-form label-width="120px" class="mt-4">
                 <el-form-item label="源表名称">
                   <el-select v-model="tableName" placeholder="请选择源表" filterable style="width: 100%;">
                     <el-option v-for="table in sourceTables" :key="table" :label="table" :value="table" />
                   </el-select>
                 </el-form-item>
                 <el-form-item label="分表选项">
                   <el-checkbox v-model="sharding" :disabled="schemaResult && schemaResult.hasCustNo === false">目标数据库需要分表 (00-99)</el-checkbox>
                   <el-alert v-if="schemaResult && schemaResult.hasCustNo === false" title="该表不是客户的业务表(无CUST_NO字段)，将全表迁移，无法选择根据客户号分表。" type="warning" show-icon style="margin-top: 10px;" :closable="false" />
                 </el-form-item>
                 <el-form-item>
                   <el-button type="primary" @click="checkSchema" :loading="checking">校验表结构</el-button>
                 </el-form-item>
               </el-form>
               
               <div v-if="schemaResult" class="mt-4">
                 <el-alert
                   v-if="schemaResult.canProceed"
                   title="校验通过：表结构一致，或可直接追加数据"
                   type="success"
                   show-icon />
                 <el-alert
                   v-else
                   title="校验未通过：存在差异或表缺失，请处理"
                   type="warning"
                   show-icon />

                 <div class="mt-4" style="font-weight: bold;">
                   源表现有数据总量：{{ schemaResult.sourceDataCount }} 条
                   <el-button 
                     v-if="sharding && hasMissingTables" 
                     type="primary" 
                     style="margin-left: 20px;" 
                     @click="createAllShardingTables" 
                     :loading="creatingAll">
                     一键创建缺失的分表
                   </el-button>
                 </div>
                 
                 <el-table :data="schemaResult.targetStatusList" border style="margin-top: 20px;">
                   <el-table-column prop="tableName" label="目标表名" width="180" />
                   <el-table-column prop="status" label="状态" width="150">
                     <template #default="scope">
                       <el-tag :type="getStatusType(scope.row.status)">{{ getStatusLabel(scope.row.status) }}</el-tag>
                     </template>
                   </el-table-column>
                   <el-table-column prop="dataCount" label="现有数据量" width="120" />
                   <el-table-column label="操作">
                     <template #default="scope">
                       <el-button 
                         v-if="['MISSING', 'DIFF_NO_DATA'].includes(scope.row.status)" 
                         size="small" 
                         type="primary" 
                         @click="createTable(scope.row.tableName)">
                         {{ scope.row.status === 'MISSING' ? '创建表' : '删除并重建' }}
                       </el-button>
                       <span v-if="scope.row.status === 'DIFF_WITH_DATA'" style="color:red; font-size: 12px;">需手动修复</span>
                     </template>
                   </el-table-column>
                 </el-table>
                 
                 <el-button 
                   type="success" 
                   class="mt-4" 
                   @click="nextStep" 
                   :disabled="!schemaResult.canProceed">
                   下一步：预迁移
                 </el-button>
               </div>
             </div>
             
             <!-- Step 3: Temp Migration & Verify -->
             <div v-if="activeStep === 2">
               <div v-if="!tempPrefix">
                 <el-button type="primary" @click="startTempMigration" :loading="migrating">开始预迁移</el-button>
                 <p class="mt-2 text-gray">将源数据复制到目标端临时表中，不影响正式业务</p>
               </div>
               <div v-else>
                 <el-alert title="预迁移完成，准备校验数据" type="success" show-icon />
                 <el-button type="primary" class="mt-4" @click="verifyMigration" :loading="verifying">执行数据校验</el-button>
               </div>
               
               <div v-if="verifyResult" class="mt-4">
                 <h3>校验报告</h3>
                 <el-alert
                   v-if="verifyResult.isTotalMatch && verifyResult.allMatch"
                   title="校验通过：所有客户数据量及数值字段均一致"
                   type="success"
                   show-icon
                   class="mb-4" />
                 <el-alert
                   v-else
                   title="校验未通过：数据存在差异，请查看下方报告"
                   type="error"
                   show-icon
                   class="mb-4" />

                 <el-descriptions border :column="2">
                   <el-descriptions-item label="源表客户数据总量">{{ verifyResult.sourceTotal }}</el-descriptions-item>
                   <el-descriptions-item label="临时表数据总量">{{ verifyResult.targetTotal }}</el-descriptions-item>
                   <el-descriptions-item label="总量对比">
                     <el-tag :type="verifyResult.isTotalMatch ? 'success' : 'danger'">
                       {{ verifyResult.isTotalMatch ? '一致' : '不一致' }}
                     </el-tag>
                   </el-descriptions-item>
                   <el-descriptions-item label="明细校验">
                     <el-tag :type="verifyResult.allMatch ? 'success' : 'danger'">
                       {{ verifyResult.allMatch ? '完全一致' : '存在差异' }}
                     </el-tag>
                   </el-descriptions-item>
                   <el-descriptions-item label="随机抽样校验">
                     <el-tag :type="verifyResult.sampleMatch ? 'success' : 'danger'">
                       {{ verifyResult.sampleMatch ? '一致' : '存在差异' }}
                     </el-tag>
                   </el-descriptions-item>
                 </el-descriptions>
                 
                 <h4 class="mt-4">{{ verifyResult.hasCustNo ? '抽样数据比对详情 (随机抽取最多3名客户，展示单行全字段)' : '抽样数据详情 (无 CUST_NO 时随机抽取展示)' }}</h4>
                 <el-table :data="verifyResult.sampleDetails" border class="mt-2" style="width: 100%;">
                   <el-table-column prop="custNo" label="客户号" width="150" align="center" />
                   <el-table-column label="源库数据 (JSON)">
                     <template #default="scope">
                       <pre style="margin: 0; font-size: 12px; white-space: pre-wrap;">{{ JSON.stringify(scope.row.sourceData, null, 2) }}</pre>
                     </template>
                   </el-table-column>
                   <el-table-column label="目标临时库数据 (JSON)">
                     <template #default="scope">
                       <pre style="margin: 0; font-size: 12px; white-space: pre-wrap;">{{ JSON.stringify(scope.row.targetData, null, 2) }}</pre>
                     </template>
                   </el-table-column>
                   <el-table-column label="匹配状态" width="100" align="center">
                     <template #default="scope">
                       <el-tag :type="scope.row.match ? 'success' : 'danger'">
                         {{ scope.row.match ? '一致' : '不一致' }}
                       </el-tag>
                     </template>
                   </el-table-column>
                 </el-table>
                 
                 <h4 class="mt-4">全量聚合校验详情 (针对数值字段)</h4>
                 <el-table :data="verifyResult.detailedReport" border class="mt-2" max-height="400">
                   <el-table-column prop="custNo" label="客户号" fixed width="150" align="center" />
                   <el-table-column label="数据条数" align="center" width="150">
                     <template #default="scope">
                       <div>源: {{scope.row.sourceCount}}</div>
                       <div>标: {{scope.row.targetCount}}</div>
                     </template>
                   </el-table-column>
                   <el-table-column v-for="col in verifyResult.numericCols" :key="col" :label="col + ' (总和/最大值/最小值)'" align="center" width="250">
                     <template #default="scope">
                       <div v-if="scope.row.metrics[col]">
                         <div :style="{color: scope.row.metrics[col].match === 'true' ? 'green' : 'red'}">
                           源: {{scope.row.metrics[col].sourceSum}} / {{scope.row.metrics[col].sourceMax}} / {{scope.row.metrics[col].sourceMin}}
                         </div>
                         <div :style="{color: scope.row.metrics[col].match === 'true' ? 'green' : 'red'}">
                           标: {{scope.row.metrics[col].targetSum}} / {{scope.row.metrics[col].targetMax}} / {{scope.row.metrics[col].targetMin}}
                         </div>
                       </div>
                     </template>
                   </el-table-column>
                   <el-table-column label="匹配状态" align="center" width="100" fixed="right">
                     <template #default="scope">
                       <el-tag :type="scope.row.match ? 'success' : 'danger'">
                         {{ scope.row.match ? '一致' : '不一致' }}
                       </el-tag>
                     </template>
                   </el-table-column>
                 </el-table>

                 <el-button 
                   type="success" 
                   class="mt-4" 
                   @click="nextStep" 
                   :disabled="!verifyResult.isTotalMatch || !verifyResult.allMatch || !verifyResult.sampleMatch">
                   确认无误，下一步
                 </el-button>
                 <el-button
                   v-if="!verifyResult.isTotalMatch || !verifyResult.allMatch || !verifyResult.sampleMatch"
                   type="danger"
                   class="mt-4"
                   style="margin-left: 20px;"
                   @click="cleanupAndReset"
                   :loading="cleaningUp">
                   删除临时表，回到首页
                 </el-button>
               </div>
             </div>
             
             <!-- Step 4: Commit -->
             <div v-if="activeStep === 3">
               <el-result
                 v-if="commitSuccess"
                 icon="success"
                 title="迁移完成"
                 sub-title="所有数据已成功写入正式表，临时表已清理。"
               >
                 <template #extra>
                   <el-button type="primary" @click="reset">发起新任务</el-button>
                 </template>
               </el-result>
               <div v-else class="text-center">
                 <el-alert title="最终确认，即将把临时表数据合并入正式表！" type="warning" show-icon :closable="false" />
                 <el-button type="danger" size="large" class="mt-4" @click="commitMigration" :loading="committing">
                   执行正式迁移
                 </el-button>
               </div>
             </div>
          </div>
        </el-card>
      </el-main>
    </el-container>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import axios from 'axios'
import { UploadFilled } from '@element-plus/icons-vue'

const dbUrls = ref({ source: '', target: '' })
const sourceTables = ref([])
const activeStep = ref(0)
const taskId = ref('')
const totalCustomers = ref(0)
const customerList = ref([])
const currentPage = ref(1)
const pageSize = ref(10)

const tableName = ref('')
const sharding = ref(false)
const checking = ref(false)
const schemaResult = ref(null)
const creatingAll = ref(false)

const migrating = ref(false)
const tempPrefix = ref('')

const verifying = ref(false)
const verifyResult = ref(null)

const committing = ref(false)
const commitSuccess = ref(false)
const cleaningUp = ref(false)

const hasMissingTables = computed(() => {
  return schemaResult.value && schemaResult.value.targetStatusList.some(t => t.status === 'MISSING')
})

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

const fetchSourceTables = async () => {
  try {
    const res = await axios.get('/oceanbase-migrator/api/migration/tables')
    if (res.data.code === 200) {
      sourceTables.value = res.data.data
    }
  } catch (e) {
    console.error('Failed to fetch source tables')
  }
}

onMounted(() => {
  fetchDbUrls()
  fetchSourceTables()
})

const handleUploadSuccess = (response) => {
  if (response.code === 200) {
    taskId.value = response.data.taskId
    totalCustomers.value = response.data.totalCustomers
    ElMessage.success('上传解析成功！')
    fetchCustomerList()
  } else {
    ElMessage.error(response.message || '上传失败')
  }
}

const fetchCustomerList = async () => {
  try {
    const res = await axios.get(`/oceanbase-migrator/api/customer/list`, {
      params: { taskId: taskId.value, page: currentPage.value, size: pageSize.value }
    })
    if (res.data.code === 200) {
      customerList.value = res.data.data.list.map(c => ({ cust_no: c }))
    }
  } catch (e) {
    ElMessage.error('获取列表失败')
  }
}

const handleSizeChange = (val) => {
  pageSize.value = val
  fetchCustomerList()
}

const handleCurrentChange = (val) => {
  currentPage.value = val
  fetchCustomerList()
}

const handleUploadError = () => {
  ElMessage.error('上传失败，请检查网络')
}

const nextStep = () => {
  activeStep.value++
}

const reset = () => {
  activeStep.value = 0
  taskId.value = ''
  tableName.value = ''
  sharding.value = false
  schemaResult.value = null
  tempPrefix.value = ''
  verifyResult.value = null
  commitSuccess.value = false
}

const checkSchema = async () => {
  if (!tableName.value) {
    ElMessage.warning('请输入源表名称')
    return
  }
  checking.value = true
  try {
    const res = await axios.get(`/oceanbase-migrator/api/migration/check-schema`, {
      params: { tableName: tableName.value, sharding: sharding.value }
    })
    if (res.data.code === 200) {
      schemaResult.value = res.data.data
      if (schemaResult.value.hasCustNo === false) {
        sharding.value = false
      }
      ElMessage.success('校验完成')
    } else {
      ElMessage.error(res.data.message)
    }
  } catch (e) {
    ElMessage.error('请求失败')
  } finally {
    checking.value = false
  }
}

const getStatusType = (status) => {
  const map = {
    'MATCH': 'success',
    'MISSING': 'danger',
    'DIFF_NO_DATA': 'warning',
    'DIFF_WITH_DATA': 'danger'
  }
  return map[status] || 'info'
}

const getStatusLabel = (status) => {
  const map = {
    'MATCH': '匹配 (或可追加)',
    'MISSING': '表缺失',
    'DIFF_NO_DATA': '结构不一致 (无数据)',
    'DIFF_WITH_DATA': '结构不一致 (有数据)'
  }
  return map[status] || status
}

const createTable = async (targetTableName) => {
  try {
    const res = await axios.post(`/oceanbase-migrator/api/migration/create-table`, null, {
      params: { sourceTableName: tableName.value, targetTableName }
    })
    if (res.data.code === 200) {
      ElMessage.success('操作成功')
      checkSchema()
    } else {
      ElMessage.error(res.data.message)
    }
  } catch (e) {
    ElMessage.error('请求失败')
  }
}

const createAllShardingTables = async () => {
  creatingAll.value = true
  try {
    const res = await axios.post(`/oceanbase-migrator/api/migration/create-sharding-tables`, null, {
      params: { tableName: tableName.value }
    })
    if (res.data.code === 200) {
      ElMessage.success('一键创建分表成功')
      checkSchema()
    } else {
      ElMessage.error(res.data.message)
    }
  } catch (e) {
    ElMessage.error('请求失败')
  } finally {
    creatingAll.value = false
  }
}

const startTempMigration = async () => {
  migrating.value = true
  try {
    const res = await axios.post(`/oceanbase-migrator/api/migration/start-temp`, null, {
      params: { taskId: taskId.value, tableName: tableName.value, sharding: sharding.value }
    })
    if (res.data.code === 200) {
      tempPrefix.value = res.data.data
      ElMessage.success('预迁移成功')
    } else {
      ElMessage.error(res.data.message)
    }
  } catch (e) {
    ElMessage.error('预迁移请求失败')
  } finally {
    migrating.value = false
  }
}

const verifyMigration = async () => {
  verifying.value = true
  try {
    const res = await axios.get(`/oceanbase-migrator/api/migration/verify`, {
      params: { taskId: taskId.value, tableName: tableName.value, tempPrefix: tempPrefix.value, sharding: sharding.value }
    })
    if (res.data.code === 200) {
      verifyResult.value = res.data.data
      ElMessage.success('校验完成')
    } else {
      ElMessage.error(res.data.message)
    }
  } catch (e) {
    ElMessage.error('校验请求失败')
  } finally {
    verifying.value = false
  }
}

const commitMigration = async () => {
  committing.value = true
  try {
    const res = await axios.post(`/oceanbase-migrator/api/migration/commit`, null, {
      params: { tableName: tableName.value, tempPrefix: tempPrefix.value, sharding: sharding.value }
    })
    if (res.data.code === 200) {
      commitSuccess.value = true
      ElMessage.success('正式迁移完成！')
    } else {
      ElMessage.error(res.data.message)
    }
  } catch (e) {
    ElMessage.error('正式迁移失败')
  } finally {
    committing.value = false
  }
}

const cleanupAndReset = async () => {
  cleaningUp.value = true
  try {
    const res = await axios.post(`/oceanbase-migrator/api/migration/cleanup-temp`, null, {
      params: { tempPrefix: tempPrefix.value, sharding: sharding.value }
    })
    if (res.data.code === 200) {
      ElMessage.success('已清理临时表')
      reset()
    } else {
      ElMessage.error(res.data.message)
    }
  } catch (e) {
    ElMessage.error('清理失败')
  } finally {
    cleaningUp.value = false
  }
}
</script>

<style>
body {
  margin: 0;
  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif;
  background-color: #f5f7fa;
}
.app-container {
  max-width: 1200px;
  margin: 0 auto;
  padding-top: 40px;
}
.header {
  text-align: center;
  color: #409EFF;
}
.box-card {
  min-height: 500px;
}
.step-content {
  margin-top: 40px;
  padding: 0 20px;
}
.mt-4 {
  margin-top: 20px;
}
.mt-2 {
  margin-top: 10px;
}
.text-gray {
  color: #909399;
  font-size: 14px;
}
.text-center {
  text-align: center;
}
.success-message {
  margin-top: 20px;
  text-align: center;
}
</style>
