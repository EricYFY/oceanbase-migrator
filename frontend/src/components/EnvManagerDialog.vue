<template>
  <el-dialog title="环境配置管理" v-model="visible" width="850px" append-to-body :close-on-click-modal="false">
    <div style="margin-bottom: 15px;">
      <el-button type="primary" @click="handleAdd">新增环境</el-button>
    </div>
    
    <el-table :data="envList" border style="width: 100%" v-loading="loading">
      <el-table-column prop="envId" label="环境ID" width="120" />
      <el-table-column prop="envName" label="环境名称" width="140" />
      <el-table-column label="源数据库 (GoldenDB / MySQL)" show-overflow-tooltip>
        <template #default="{ row }">
          {{ row.sourceUrl }}
        </template>
      </el-table-column>
      <el-table-column label="目标数据库 (OceanBase)" show-overflow-tooltip>
        <template #default="{ row }">
          {{ row.targetUrl }}
        </template>
      </el-table-column>
      <el-table-column label="操作" width="190" fixed="right" align="center">
        <template #default="{ row }">
          <el-button type="primary" link @click="handleEdit(row)">编辑</el-button>
          <el-button type="success" link @click="handleCopy(row)">复制</el-button>
          <el-button type="danger" link @click="handleDelete(row)" :disabled="row.envId === 'DEFAULT'">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 增改弹窗 -->
    <el-dialog :title="isEdit ? '编辑环境' : '新增环境'" v-model="formVisible" width="650px" append-to-body :close-on-click-modal="false">
      <el-form :model="form" :rules="rules" ref="formRef" label-width="150px">
        <el-form-item label="环境ID" prop="envId">
          <el-input v-model="form.envId" placeholder="例如: DEV, SIT, UAT, PROD" :disabled="isEdit" />
        </el-form-item>
        <el-form-item label="环境名称" prop="envName">
          <el-input v-model="form.envName" placeholder="例如: 开发环境, 测试环境, 生产环境" />
        </el-form-item>
        
        <el-divider content-position="left">源数据库配置 (Source DB)</el-divider>
        <el-form-item label="源库 JDBC URL" prop="sourceUrl">
          <el-input v-model="form.sourceUrl" placeholder="jdbc:mysql://ip:port/database" />
        </el-form-item>
        <el-form-item label="源库用户名" prop="sourceUsername">
          <el-input v-model="form.sourceUsername" placeholder="root" />
        </el-form-item>
        <el-form-item label="源库密码" prop="sourcePassword">
          <el-input v-model="form.sourcePassword" type="password" show-password />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" plain size="small" @click="testSourceConnection" :loading="testingSource">🔌 源库测试链接</el-button>
        </el-form-item>

        <el-divider content-position="left">目标数据库配置 (Target DB)</el-divider>
        <el-form-item label="目标库 JDBC URL" prop="targetUrl">
          <el-input v-model="form.targetUrl" placeholder="jdbc:mysql://ip:port/database" />
        </el-form-item>
        <el-form-item label="目标库用户名" prop="targetUsername">
          <el-input v-model="form.targetUsername" placeholder="root" />
        </el-form-item>
        <el-form-item label="目标库密码" prop="targetPassword">
          <el-input v-model="form.targetPassword" type="password" show-password />
        </el-form-item>
        <el-form-item>
          <el-button type="success" plain size="small" @click="testTargetConnection" :loading="testingTarget">🔌 目标库测试链接</el-button>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" @click="submitForm" :loading="submitting">保存</el-button>
      </template>
    </el-dialog>
  </el-dialog>
</template>

<script setup>
import { ref, reactive } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import axios from 'axios'

const API_BASE = '/oceanbase-migrator/api/env'
const visible = ref(false)
const envList = ref([])
const loading = ref(false)

const emit = defineEmits(['env-updated'])

const formVisible = ref(false)
const isEdit = ref(false)
const formRef = ref(null)
const submitting = ref(false)
const testingSource = ref(false)
const testingTarget = ref(false)

const form = reactive({
  envId: '',
  envName: '',
  sourceUrl: '',
  sourceUsername: '',
  sourcePassword: '',
  targetUrl: '',
  targetUsername: '',
  targetPassword: ''
})

const rules = {
  envId: [{ required: true, message: '环境ID不能为空', trigger: 'blur' }],
  envName: [{ required: true, message: '环境名称不能为空', trigger: 'blur' }],
  sourceUrl: [{ required: true, message: '源库 JDBC URL 不能为空', trigger: 'blur' }],
  sourceUsername: [{ required: true, message: '源库用户名不能为空', trigger: 'blur' }],
  sourcePassword: [{ required: true, message: '源库密码不能为空', trigger: 'blur' }],
  targetUrl: [{ required: true, message: '目标库 JDBC URL 不能为空', trigger: 'blur' }],
  targetUsername: [{ required: true, message: '目标库用户名不能为空', trigger: 'blur' }],
  targetPassword: [{ required: true, message: '目标库密码不能为空', trigger: 'blur' }]
}

const open = () => {
  visible.value = true
  fetchEnvs()
}

const fetchEnvs = async () => {
  loading.value = true
  try {
    const res = await axios.get(`${API_BASE}/list`)
    if (res.data.code === 200) {
      envList.value = res.data.data || []
      emit('env-updated', envList.value)
    }
  } catch (error) {
    ElMessage.error('获取环境列表失败')
  } finally {
    loading.value = false
  }
}

const handleAdd = () => {
  isEdit.value = false
  Object.keys(form).forEach(k => form[k] = '')
  formVisible.value = true
}

const handleEdit = (row) => {
  isEdit.value = true
  Object.keys(form).forEach(k => form[k] = row[k] || '')
  formVisible.value = true
}

const handleCopy = (row) => {
  isEdit.value = false
  Object.keys(form).forEach(k => {
    if (k === 'envId' || k === 'envName') {
      form[k] = ''
    } else {
      form[k] = row[k] || ''
    }
  })
  formVisible.value = true
}

const handleDelete = (row) => {
  if (row.envId === 'DEFAULT') {
    ElMessage.warning('默认环境不能删除')
    return
  }
  ElMessageBox.confirm(`确定要删除环境 [${row.envName} (${row.envId})] 吗？`, '警告', { type: 'warning' }).then(async () => {
    try {
      const res = await axios.post(`${API_BASE}/delete?envId=${row.envId}`)
      if (res.data.code === 200) {
        ElMessage.success('删除成功')
        fetchEnvs()
      } else {
        ElMessage.error(res.data.message || '删除失败')
      }
    } catch (e) {
      ElMessage.error('请求失败')
    }
  }).catch(() => {})
}

const submitForm = async () => {
  if (!formRef.value) return
  await formRef.value.validate(async (valid) => {
    if (valid) {
      submitting.value = true
      try {
        const url = isEdit.value ? `${API_BASE}/update` : `${API_BASE}/add`
        const res = await axios.post(url, form)
        if (res.data.code === 200) {
          ElMessage.success('保存成功')
          formVisible.value = false
          fetchEnvs()
        } else {
          ElMessage.error(res.data.message || '保存失败')
        }
      } catch (e) {
        ElMessage.error('保存请求异常')
      } finally {
        submitting.value = false
      }
    }
  })
}

const testSourceConnection = async () => {
  if (!form.sourceUrl) {
    ElMessage.warning('请先填写源库 JDBC URL')
    return
  }
  testingSource.value = true
  try {
    const params = new URLSearchParams()
    params.append('url', form.sourceUrl)
    params.append('username', form.sourceUsername || '')
    params.append('password', form.sourcePassword || '')
    const res = await axios.post(`${API_BASE}/test-connection`, params)
    if (res.data.code === 200) {
      ElMessage.success('【源数据库】连接测试成功！')
    } else {
      ElMessage.error(res.data.message || '【源数据库】连接失败')
    }
  } catch (e) {
    ElMessage.error('测试源库连接请求异常')
  } finally {
    testingSource.value = false
  }
}

const testTargetConnection = async () => {
  if (!form.targetUrl) {
    ElMessage.warning('请先填写目标库 JDBC URL')
    return
  }
  testingTarget.value = true
  try {
    const params = new URLSearchParams()
    params.append('url', form.targetUrl)
    params.append('username', form.targetUsername || '')
    params.append('password', form.targetPassword || '')
    const res = await axios.post(`${API_BASE}/test-connection`, params)
    if (res.data.code === 200) {
      ElMessage.success('【目标数据库】连接测试成功！')
    } else {
      ElMessage.error(res.data.message || '【目标数据库】连接失败')
    }
  } catch (e) {
    ElMessage.error('测试目标库连接请求异常')
  } finally {
    testingTarget.value = false
  }
}

defineExpose({
  open,
  fetchEnvs
})
</script>
