<template>
  <div style="max-width: 1250px; margin: 20px auto; padding: 0 20px;">
    <el-card shadow="hover">
      <template #header>
        <div style="display: flex; align-items: center; justify-content: space-between;">
          <div>
            <span style="font-size: 18px; font-weight: 600; color: #303133;">🔍 校验迁移结果 (全库/多表迁移质量对比与核验)</span>
            <div style="font-size: 13px; color: #909399; margin-top: 4px;">
              导入客户名单，批量勾选业务表，深度核对目标库与源库的表结构及数据内容一致性（以源库数据为准，主键匹配且源字段一致即可）
            </div>
          </div>
          <el-button size="small" @click="$router.push('/')">返回首页</el-button>
        </div>
      </template>

      <!-- 步骤导航 -->
      <el-steps :active="activeStep" finish-status="success" simple style="margin-bottom: 25px;">
        <el-step title="1. 导入待校验客户名单" />
        <el-step title="2. 选择源表并执行多表核验" />
        <el-step title="3. 查看核验结果与差异明细" />
      </el-steps>

      <!-- Step 1: 导入待校验客户名单 -->
      <div v-if="activeStep === 0">
        <div style="max-width: 700px; margin: 20px auto; text-align: center;">
          <el-upload
            class="upload-demo"
            drag
            action=""
            :auto-upload="false"
            :show-file-list="false"
            :on-change="handleFileChange"
            accept=".txt,.csv,.xlsx,.xls"
          >
            <el-icon class="el-icon--upload" style="font-size: 55px; color: #409EFF;"><upload-filled /></el-icon>
            <div class="el-upload__text" style="margin-top: 10px;">
              将客户号文件拖到此处，或 <em>点击上传</em>
            </div>
            <template #tip>
              <div class="el-upload__tip" style="color: #909399; font-size: 13px; margin-top: 8px;">
                支持 TXT/CSV/Excel 文件（每行一个客户号或首列为客户号），单批次建议 5000 客户左右
              </div>
            </template>
          </el-upload>

          <div v-if="taskId" style="margin-top: 25px; padding: 16px 22px; background-color: #f0f9eb; border: 1px solid #e1f3d8; border-radius: 10px; text-align: left; display: flex; justify-content: space-between; align-items: center; box-shadow: 0 2px 12px 0 rgba(0, 0, 0, 0.04);">
            <div>
              <div style="display: flex; align-items: center; gap: 8px;">
                <span style="color: #67C23A; font-weight: bold; font-size: 16px;">✓ 客户名单导入成功</span>
                <el-tag type="success" size="small" effect="dark" round>共 {{ totalCustomers }} 位客户</el-tag>
              </div>
              <div style="font-size: 13px; color: #606266; margin-top: 6px;">
                任务 ID: <code style="font-weight: 600; color: #409EFF; font-family: monospace;">{{ taskId }}</code>
              </div>
            </div>
            <div style="display: flex; gap: 12px;">
              <el-button size="default" @click="showCustomerListModal = true">👥 查看客户号列表</el-button>
              <el-button type="primary" size="default" @click="goToStep2">下一步：选择校验表 →</el-button>
            </div>
          </div>
        </div>
      </div>

      <!-- Step 2: 选择源表并执行多表核验 -->
      <div v-if="activeStep === 1 || activeStep === 2">
        <!-- 顶部操作栏 -->
        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 15px; flex-wrap: wrap; gap: 10px;">
          <div style="display: flex; align-items: center; gap: 15px;">
            <el-input
              v-model="searchKeyword"
              placeholder="搜索源表名称..."
              clearable
              prefix-icon="Search"
              style="width: 240px;"
            />
            <el-button size="small" @click="selectAllTables">全选所有表</el-button>
            <el-button size="small" @click="clearSelectedTables">清空已选</el-button>
          </div>
          <div style="display: flex; gap: 12px; align-items: center;">
            <span style="font-size: 14px; color: #606266;">
              已勾选: <strong style="color: #409EFF; font-size: 16px;">{{ selectedTables.length }}</strong> / {{ sourceTables.length }} 张表
            </span>
            <el-button
              type="primary"
              size="large"
              :disabled="selectedTables.length === 0"
              :loading="verifying"
              @click="startVerification"
            >
              🚀 开始批量校验选中的 {{ selectedTables.length }} 张表
            </el-button>
          </div>
        </div>

        <!-- 源表勾选列表 (Step 2 进行中) -->
        <div v-if="activeStep === 1">
          <el-table
            ref="sourceTableListRef"
            :data="filteredSourceTables"
            border
            style="width: 100%;"
            max-height="450"
            v-loading="loadingSourceTables"
            @selection-change="handleSelectionChange"
          >
            <el-table-column type="selection" width="55" align="center" />
            <el-table-column type="index" label="序号" width="70" align="center" />
            <el-table-column prop="name" label="源表名称" min-width="200" style="font-family: monospace; font-weight: 600;">
              <template #default="{ row }">
                <span style="font-family: monospace; font-size: 14px; font-weight: 600;">{{ row.name }}</span>
                <el-tag v-if="row.name.toLowerCase() === 'tbsp_data'" size="small" type="warning" effect="dark" style="margin-left: 8px;">
                  100分表 + itsp_jnl 关联过滤
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="校验规则与说明" min-width="240">
              <template #default="{ row }">
                <span v-if="row.name.toLowerCase() === 'tbsp_data'" style="color: #E6A23C; font-size: 13px;">
                  目标库100张分表(tbsp_data_00~99)，关联 itsp_jnl 抽取流水并按后两位路由核验主键 (SERIAL_NO)
                </span>
                <span v-else style="color: #606266; font-size: 13px;">
                  核验源库客户数据是否在目标库存在相同主键且字段一致（目标库多余数据不影响匹配）
                </span>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <!-- 校验结果大盘 (Step 3 完成后) -->
        <div v-if="activeStep === 2">
          <!-- 统计概览卡片 -->
          <div style="display: flex; gap: 15px; margin-bottom: 20px; flex-wrap: wrap;">
            <div style="flex: 1; min-width: 180px; padding: 15px; background-color: #f4f4f5; border-radius: 8px; text-align: center;">
              <div style="font-size: 13px; color: #909399;">总校验表数</div>
              <div style="font-size: 22px; font-weight: bold; color: #303133; margin-top: 5px;">{{ verifyResults.length }}</div>
            </div>
            <div style="flex: 1; min-width: 180px; padding: 15px; background-color: #f0f9eb; border-radius: 8px; text-align: center;">
              <div style="font-size: 13px; color: #67C23A;">源库数据全部对齐</div>
              <div style="font-size: 22px; font-weight: bold; color: #67C23A; margin-top: 5px;">{{ allMatchTableCount }}</div>
            </div>
            <div style="flex: 1; min-width: 180px; padding: 15px; background-color: #fef0f0; border-radius: 8px; text-align: center;">
              <div style="font-size: 13px; color: #F56C6C;">存在数据缺失或字段差异</div>
              <div style="font-size: 22px; font-weight: bold; color: #F56C6C; margin-top: 5px;">{{ hasDiffTableCount }}</div>
            </div>
            <div style="display: flex; align-items: center;">
              <el-button @click="activeStep = 1">← 重新选择表</el-button>
            </div>
          </div>

          <!-- 提示条 -->
          <el-alert
            title="数据核验准则：仅校验源库中存在的客户数据，若在目标库能找到相同主键且源表字段值完全一致即判定为匹配（目标库允许多余数据）。"
            type="info"
            show-icon
            :closable="false"
            style="margin-bottom: 15px;"
          />

          <!-- 结果明细表格 -->
          <el-table :data="filteredVerifyResults" border style="width: 100%;">
            <el-table-column type="index" label="序号" width="60" align="center" />
            <el-table-column prop="tableName" label="表名称" min-width="180" style="font-family: monospace; font-weight: 600;">
              <template #default="{ row }">
                <span style="font-family: monospace; font-weight: 600; font-size: 14px;">{{ row.tableName }}</span>
                <el-tag v-if="row.isTbspData" size="small" type="warning" effect="dark" style="margin-left: 6px;">100分表</el-tag>
              </template>
            </el-table-column>
            
            <el-table-column label="表结构校验" width="160" align="center">
              <template #default="{ row }">
                <div style="display: flex; flex-direction: column; align-items: center; gap: 4px;">
                  <el-tag :type="row.schemaStatus === 'MATCH' ? 'success' : 'danger'">
                    {{ row.schemaStatus === 'MATCH' ? '结构一致' : (row.schemaStatus === 'MISSING' ? '目标表缺失' : '存在差异') }}
                  </el-tag>
                  <el-button link type="primary" size="small" @click="openSchemaModal(row)">结构详情</el-button>
                </div>
              </template>
            </el-table-column>

            <el-table-column prop="sourceTotalRecords" label="源库客户数据量" width="140" align="center">
              <template #default="{ row }">
                <strong style="color: #303133;">{{ row.sourceTotalRecords }}</strong> 条
              </template>
            </el-table-column>

            <el-table-column prop="targetTotalRecords" label="目标库对应数据量" width="140" align="center">
              <template #default="{ row }">
                <strong style="color: #303133;">{{ row.targetTotalRecords }}</strong> 条
              </template>
            </el-table-column>

            <el-table-column label="数据一致性核验" width="220" align="center">
              <template #default="{ row }">
                <div style="display: flex; flex-direction: column; align-items: center; gap: 4px;">
                  <el-tag v-if="row.dataStatus === 'NO_DATA'" type="info">源库无客户数据</el-tag>
                  <el-tag v-else-if="row.dataStatus === 'MATCH'" type="success">✓ 源数据全部匹配 ({{ row.matchRecords }})</el-tag>
                  <el-tag v-else type="danger">❌ 存在差异 ({{ row.diffRecords }} 客户未完全匹配)</el-tag>
                  <el-button v-if="row.dataStatus !== 'NO_DATA'" link type="primary" size="small" @click="openDataModal(row)">
                    数据差异详情
                  </el-button>
                </div>
              </template>
            </el-table-column>

            <el-table-column label="操作" width="140" align="center">
              <template #default="{ row }">
                <el-button size="small" type="primary" plain @click="openDataModal(row)">
                  🔍 查验明细
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </div>
    </el-card>

    <!-- 客户号列表 Modal (大气加宽版) -->
    <el-dialog v-model="showCustomerListModal" title="👥 导入待核验客户名单详情" width="820px" destroy-on-close>
      <div style="background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 14px 20px; margin-bottom: 16px; display: flex; justify-content: space-between; align-items: center;">
        <div style="display: flex; align-items: center; gap: 15px;">
          <span style="font-size: 14px; color: #475569;">
            任务批次: <code style="color: #3b82f6; font-weight: 600; font-family: monospace; font-size: 13px;">{{ taskId }}</code>
          </span>
          <el-tag type="success" size="small" effect="plain" style="font-weight: 600;">
            共解析 {{ totalCustomers }} 位客户
          </el-tag>
        </div>
        <span style="font-size: 12px; color: #94a3b8;">支持分页查验与主键关联</span>
      </div>

      <el-table :data="customerListPage" border style="width: 100%;" max-height="460">
        <el-table-column type="index" label="序号" width="90" align="center" />
        <el-table-column label="客户号 (CUST_NO)" align="center">
          <template #default="scope">
            <span style="font-family: monospace; font-size: 15px; font-weight: 600; color: #1e293b; letter-spacing: 0.5px;">
              {{ scope.row }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="校验状态" width="160" align="center">
          <template #default>
            <el-tag size="small" type="info">待多表批量核对</el-tag>
          </template>
        </el-table-column>
      </el-table>
      <div style="display: flex; justify-content: flex-end; margin-top: 18px;">
        <el-pagination
          v-model:current-page="customerCurrentPage"
          v-model:page-size="customerPageSize"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next, jumper"
          :total="totalCustomers"
          @current-change="fetchCustomerList"
          @size-change="fetchCustomerList"
        />
      </div>
    </el-dialog>

    <!-- 进度条对话框 -->
    <el-dialog
      v-model="progressDialogVisible"
      title="正在执行全表迁移核验..."
      width="500px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
      :show-close="false"
    >
      <div style="text-align: center; padding: 15px 0;">
        <el-progress
          type="circle"
          :percentage="taskProgress"
          :status="taskStatus === 'FAILED' ? 'exception' : (taskStatus === 'SUCCESS' ? 'success' : '')"
          :width="120"
        />
        <div style="margin-top: 20px; font-size: 15px; font-weight: 500; color: #303133;">
          {{ taskMessage }}
        </div>
        <div style="margin-top: 8px; font-size: 12px; color: #909399;">
          线程池并发控制 &lt;= 6，严格控制数据库连接数 &lt;= 10
        </div>
      </div>
    </el-dialog>

    <!-- 表结构详情 Modal -->
    <el-dialog v-model="schemaModalVisible" :title="'表结构差异详情 - [' + (currentTable ? currentTable.tableName : '') + ']'" width="850px">
      <div v-if="currentTable && currentTable.isTbspData && currentShardedSchemaSummary">
        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px;">
          <div>
            <span>100 张分表状态概览：</span>
            <el-tag type="success" size="small" style="margin-left: 8px;">完全一致: {{ currentShardedSchemaSummary.matchSubCount }}</el-tag>
            <el-tag type="danger" size="small" style="margin-left: 8px;" v-if="currentShardedSchemaSummary.diffSubCount > 0">存在差异: {{ currentShardedSchemaSummary.diffSubCount }}</el-tag>
            <el-tag type="info" size="small" style="margin-left: 8px;" v-if="currentShardedSchemaSummary.missingSubCount > 0">缺失: {{ currentShardedSchemaSummary.missingSubCount }}</el-tag>
          </div>
          <div style="display: flex; align-items: center; gap: 8px;">
            <span style="font-size: 13px; color: #606266;">选择查看分表:</span>
            <el-select v-model="selectedSubTableName" placeholder="选择分表" size="small" style="width: 180px;" @change="onSubTableChange">
              <el-option
                v-for="sub in currentShardedSchemaSummary.subTableDetails"
                :key="sub.subTableName"
                :label="sub.subTableName + ' (' + (sub.status === 'MATCH' ? '一致' : '差异') + ')'"
                :value="sub.subTableName"
              />
            </el-select>
          </div>
        </div>
      </div>

      <el-table :data="currentSchemaDiffList" border style="width: 100%;" max-height="400">
        <el-table-column prop="sourceColName" label="源表字段名" min-width="160" />
        <el-table-column prop="sourceColType" label="源表字段类型" width="140" />
        <el-table-column prop="targetColName" label="目标表字段名" min-width="160" />
        <el-table-column prop="targetColType" label="目标表字段类型" width="140" />
        <el-table-column label="比对状态" width="120" align="center">
          <template #default="scope">
            <el-tag v-if="scope.row.diffType === 'MATCH'" type="success">一致</el-tag>
            <el-tag v-else-if="scope.row.diffType === 'TYPE_DIFF'" type="warning">类型不同</el-tag>
            <el-tag v-else-if="scope.row.diffType === 'SOURCE_ONLY'" type="danger">目标表缺失</el-tag>
            <el-tag v-else type="info">目标表多出</el-tag>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 数据核验明细 Modal (以客户为主维度，支持展开查看每条不一致主键记录) -->
    <el-dialog v-model="dataModalVisible" :title="'数据核验明细 - [' + (currentTable ? currentTable.tableName : '') + ']'" width="1050px" destroy-on-close>
      <!-- 状态筛选器与客户号搜索 -->
      <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 15px; flex-wrap: wrap; gap: 10px;">
        <el-radio-group v-model="detailFilterStatus" size="small" @change="fetchTableDetails(1)">
          <el-radio-button label="ALL">全部客户 ({{ tableDetailStats.totalCount }})</el-radio-button>
          <el-radio-button label="DIFF_ONLY">
            <span style="color: #F56C6C; font-weight: bold;">仅看不一致客户 ({{ tableDetailStats.diffCount }})</span>
          </el-radio-button>
          <el-radio-button label="MATCH_ONLY">
            <span style="color: #67C23A;">仅看完全一致客户 ({{ tableDetailStats.matchCount }})</span>
          </el-radio-button>
        </el-radio-group>
        <el-input
          v-model="detailSearchKeyword"
          placeholder="搜索客户号 (CUST_NO)"
          size="small"
          clearable
          style="width: 220px;"
          @input="fetchTableDetails(1)"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
      </div>

      <el-table :data="tableDetailList" border style="width: 100%;" v-loading="loadingDetails" max-height="520" row-key="custNo">
        <!-- 展开行：展示该客户下每条不一致的数据明细 -->
        <el-table-column type="expand" width="50">
          <template #default="{ row }">
            <div style="padding: 12px 20px; background: #fafafa; border-radius: 6px;">
              <div v-if="row.match">
                <el-alert
                  type="success"
                  :closable="false"
                  :title="`✓ 客户 [${row.custNo}] 在源库的全部 ${row.sourceCount} 条记录在目标库中均 100% 精确对齐！`"
                />
                <div style="margin-top: 12px; display: grid; grid-template-columns: 1fr 1fr; gap: 15px;">
                  <div>
                    <div style="font-weight: 600; color: #409EFF; margin-bottom: 6px;">源库记录示例 (主键: {{ row.samplePk }})</div>
                    <pre style="margin: 0; padding: 10px; background: #fff; border: 1px solid #dcdfe6; border-radius: 4px; font-size: 11px; white-space: pre-wrap; max-height: 180px; overflow-y: auto;">{{ JSON.stringify(row.sourceData, null, 2) }}</pre>
                  </div>
                  <div>
                    <div style="font-weight: 600; color: #67C23A; margin-bottom: 6px;">目标库对应记录 (相同主键: {{ row.samplePk }})</div>
                    <pre style="margin: 0; padding: 10px; background: #fff; border: 1px solid #dcdfe6; border-radius: 4px; font-size: 11px; white-space: pre-wrap; max-height: 180px; overflow-y: auto;">{{ JSON.stringify(row.targetData, null, 2) }}</pre>
                  </div>
                </div>
              </div>
              <div v-else>
                <div style="font-size: 14px; font-weight: 600; color: #F56C6C; margin-bottom: 10px;">
                  ⚠️ 该客户共查出 {{ row.diffCount || (row.diffItems ? row.diffItems.length : 1) }} 条异常/不一致记录：
                </div>
                <div v-for="(item, idx) in (row.diffItems || [])" :key="idx" style="margin-bottom: 15px; border: 1px solid #fbc4c4; border-radius: 6px; padding: 12px; background: #fff;">
                  <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px;">
                    <div>
                      <strong style="color: #303133; font-family: monospace;">主键标识: {{ item.pk }}</strong>
                      <el-tag :type="item.diffType === 'MISSING_IN_TARGET' ? 'danger' : 'warning'" size="small" style="margin-left: 10px;">
                        {{ item.diffType === 'MISSING_IN_TARGET' ? '🔴 目标库缺失此记录' : '🟡 字段值不一致' }}
                      </el-tag>
                    </div>
                    <div style="font-size: 12px; color: #909399;">
                      {{ item.description }}
                    </div>
                  </div>

                  <div style="display: grid; grid-template-columns: 1fr 1fr; gap: 15px; margin-top: 8px;">
                    <div>
                      <div style="font-size: 12px; font-weight: 600; color: #409EFF; margin-bottom: 4px;">源库该条数据 (主键: {{ item.pk }})</div>
                      <pre style="margin: 0; padding: 8px; background: #f4f4f5; border-radius: 4px; font-size: 11px; white-space: pre-wrap; max-height: 150px; overflow-y: auto;">{{ JSON.stringify(item.sourceRow, null, 2) }}</pre>
                    </div>
                    <div>
                      <div style="font-size: 12px; font-weight: 600; color: #67C23A; margin-bottom: 4px;">目标库对应记录 (主键: {{ item.pk }})</div>
                      <div v-if="item.targetRow">
                        <pre style="margin: 0; padding: 8px; background: #f4f4f5; border-radius: 4px; font-size: 11px; white-space: pre-wrap; max-height: 150px; overflow-y: auto;">{{ JSON.stringify(item.targetRow, null, 2) }}</pre>
                      </div>
                      <div v-else style="padding: 20px; background: #fef0f0; border-radius: 4px; color: #F56C6C; font-size: 12px; text-align: center;">
                        ❌ 目标库中未查询到主键为 [{{ item.pk }}] 的记录
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column prop="custNo" label="客户号 (CUST_NO)" width="180" align="center">
          <template #default="{ row }">
            <span style="font-family: monospace; font-size: 14px; font-weight: 600;">{{ row.custNo }}</span>
          </template>
        </el-table-column>

        <el-table-column label="数据条数 (源库 / 目标库)" width="180" align="center">
          <template #default="{ row }">
            <span><strong>{{ row.sourceCount }}</strong> 条 / <strong>{{ row.targetCount }}</strong> 条</span>
          </template>
        </el-table-column>

        <el-table-column label="核验结果状态" width="180" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.match" type="success">✓ 全部一致 ({{ row.sourceCount }}条)</el-tag>
            <el-tag v-else type="danger">❌ {{ row.diffCount || 1 }} 条不一致 ({{ row.matchCount || 0 }}条对齐)</el-tag>
          </template>
        </el-table-column>

        <el-table-column label="核验原因与差异摘要" min-width="260">
          <template #default="{ row }">
            <div v-if="row.match" style="color: #67C23A; font-size: 13px;">
              源库记录在目标库均已找到对应主键且字段值完全匹配
            </div>
            <div v-else style="color: #F56C6C; font-size: 13px;">
              <span v-if="row.diffItems && row.diffItems.length > 0">
                {{ row.diffItems[0].description }}
                <span v-if="row.diffItems.length > 1">（等共 {{ row.diffItems.length }} 处差异）</span>
              </span>
              <span v-else>存在未对齐字段或目标库缺失主键记录</span>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <div style="display: flex; justify-content: flex-end; margin-top: 15px;" v-if="tableDetailStats.total > 0">
        <el-pagination
          v-model:current-page="detailCurrentPage"
          v-model:page-size="detailPageSize"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next, jumper"
          :total="tableDetailStats.total"
          @current-change="fetchTableDetails"
          @size-change="fetchTableDetails(1)"
        />
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import axios from 'axios'
import { UploadFilled, Search } from '@element-plus/icons-vue'

const activeStep = ref(0)
const taskId = ref('')
const totalCustomers = ref(0)

// 客户名单 Modal
const showCustomerListModal = ref(false)
const customerListPage = ref([])
const customerCurrentPage = ref(1)
const customerPageSize = ref(10)

// 源表选择
const sourceTables = ref([])
const loadingSourceTables = ref(false)
const selectedTables = ref([])
const searchKeyword = ref('')
const sourceTableListRef = ref(null)

// 校验执行与进度
const verifying = ref(false)
const progressDialogVisible = ref(false)
const currentProgressId = ref('')
const taskProgress = ref(0)
const taskStatus = ref('RUNNING')
const taskMessage = ref('')
const verifyResults = ref([])

// 详情 Modal
const schemaModalVisible = ref(false)
const currentTable = ref(null)
const currentSchemaDiffList = ref([])
const currentShardedSchemaSummary = ref(null)
const selectedSubTableName = ref('')

const dataModalVisible = ref(false)
const detailFilterStatus = ref('ALL')
const detailSearchKeyword = ref('')
const detailCurrentPage = ref(1)
const detailPageSize = ref(10)
const tableDetailList = ref([])
const loadingDetails = ref(false)
const tableDetailStats = ref({ total: 0, totalCount: 0, diffCount: 0, matchCount: 0 })

// 过滤表列表
const filteredSourceTables = computed(() => {
  if (!searchKeyword.value || !searchKeyword.value.trim()) {
    return sourceTables.value.map(t => ({ name: t }))
  }
  const kw = searchKeyword.value.trim().toLowerCase()
  return sourceTables.value
    .filter(t => t.toLowerCase().includes(kw))
    .map(t => ({ name: t }))
})

const filteredVerifyResults = computed(() => {
  if (!searchKeyword.value || !searchKeyword.value.trim()) {
    return verifyResults.value
  }
  const kw = searchKeyword.value.trim().toLowerCase()
  return verifyResults.value.filter(r => r.tableName.toLowerCase().includes(kw))
})

const allMatchTableCount = computed(() => {
  return verifyResults.value.filter(r => r.schemaStatus === 'MATCH' && (r.dataStatus === 'MATCH' || r.dataStatus === 'NO_DATA')).length
})

const hasDiffTableCount = computed(() => {
  return verifyResults.value.filter(r => r.schemaStatus !== 'MATCH' || r.dataStatus === 'DIFF').length
})

// Step 1: 文件上传
const handleFileChange = async (uploadFile) => {
  const file = uploadFile.raw
  if (!file) return

  const formData = new FormData()
  formData.append('file', file)

  try {
    const res = await axios.post('/oceanbase-migrator/api/customer/upload', formData, {
      headers: { 'Content-Type': 'multipart/form-data' }
    })
    if (res.data && res.data.code === 200) {
      taskId.value = res.data.data.taskId
      totalCustomers.value = res.data.data.totalCustomers
      ElMessage.success('成功导入 ' + totalCustomers.value + ' 位待核验客户！')
      fetchCustomerList(1)
    } else {
      ElMessage.error(res.data?.message || '客户名单上传失败')
    }
  } catch (e) {
    ElMessage.error('上传出错: ' + e.message)
  }
}

const fetchCustomerList = async (page = 1) => {
  customerCurrentPage.value = page
  if (!taskId.value) return
  try {
    const res = await axios.get('/oceanbase-migrator/api/customer/list', {
      params: { taskId: taskId.value, page: customerCurrentPage.value, size: customerPageSize.value }
    })
    if (res.data && res.data.code === 200) {
      customerListPage.value = res.data.data.list
    }
  } catch (e) {
    console.error(e)
  }
}

const goToStep2 = async () => {
  activeStep.value = 1
  await fetchSourceTables()
}

const fetchSourceTables = async () => {
  loadingSourceTables.value = true
  try {
    const res = await axios.get('/oceanbase-migrator/api/migration/tables')
    if (res.data && res.data.code === 200) {
      sourceTables.value = res.data.data
    }
  } catch (e) {
    ElMessage.error('获取源表列表失败: ' + e.message)
  } finally {
    loadingSourceTables.value = false
  }
}

const handleSelectionChange = (selection) => {
  selectedTables.value = selection.map(item => item.name)
}

const selectAllTables = () => {
  if (sourceTableListRef.value) {
    sourceTableListRef.value.toggleAllSelection()
  }
}

const clearSelectedTables = () => {
  if (sourceTableListRef.value) {
    sourceTableListRef.value.clearSelection()
  }
}

// Step 2 -> Step 3: 开始批量校验
const startVerification = async () => {
  if (!taskId.value) {
    ElMessage.warning('请先在第 1 步上传待核验客户名单')
    return
  }
  if (selectedTables.value.length === 0) {
    ElMessage.warning('请至少选择一张需要核验的源表')
    return
  }

  verifying.value = true
  taskProgress.value = 0
  taskStatus.value = 'RUNNING'
  taskMessage.value = '正在初始化核验任务...'
  progressDialogVisible.value = true

  try {
    const formData = new URLSearchParams()
    formData.append('taskId', taskId.value)
    selectedTables.value.forEach(t => formData.append('tableNames', t))

    const res = await axios.post('/oceanbase-migrator/api/migration/verify-result/start', formData)
    if (res.data && res.data.code === 200) {
      currentProgressId.value = res.data.data
      pollProgress()
    } else {
      progressDialogVisible.value = false
      verifying.value = false
      ElMessage.error(res.data?.message || '启动核验任务失败')
    }
  } catch (e) {
    progressDialogVisible.value = false
    verifying.value = false
    ElMessage.error('启动核验出错: ' + e.message)
  }
}

const pollProgress = async () => {
  if (!currentProgressId.value) return

  try {
    const res = await axios.get('/oceanbase-migrator/api/migration/progress', {
      params: { progressId: currentProgressId.value }
    })

    if (res.data && res.data.code === 200) {
      const info = res.data.data
      taskProgress.value = info.percentage
      taskMessage.value = info.message
      taskStatus.value = info.status

      if (info.status === 'SUCCESS') {
        verifyResults.value = info.resultData || []
        setTimeout(() => {
          progressDialogVisible.value = false
          verifying.value = false
          activeStep.value = 2
          ElMessage.success('批量校验完成！已为您生成核验大盘')
        }, 800)
      } else if (info.status === 'FAILED') {
        setTimeout(() => {
          progressDialogVisible.value = false
          verifying.value = false
          ElMessage.error(info.message || '核验任务失败')
        }, 1000)
      } else {
        setTimeout(pollProgress, 1000)
      }
    }
  } catch (e) {
    console.error(e)
    setTimeout(pollProgress, 2000)
  }
}

// 表结构详情
const openSchemaModal = async (row) => {
  currentTable.value = row
  currentSchemaDiffList.value = []
  currentShardedSchemaSummary.value = null
  selectedSubTableName.value = ''
  schemaModalVisible.value = true

  try {
    const res = await axios.get('/oceanbase-migrator/api/migration/verify-result/schema-details', {
      params: { progressId: currentProgressId.value, tableName: row.tableName }
    })
    if (res.data && res.data.code === 200) {
      if (row.isTbspData) {
        currentShardedSchemaSummary.value = res.data.data
        if (res.data.data.subTableDetails && res.data.data.subTableDetails.length > 0) {
          selectedSubTableName.value = res.data.data.subTableDetails[0].subTableName
          currentSchemaDiffList.value = res.data.data.subTableDetails[0].diffs
        }
      } else {
        currentSchemaDiffList.value = res.data.data || []
      }
    }
  } catch (e) {
    ElMessage.error('获取表结构差异失败: ' + e.message)
  }
}

const onSubTableChange = (subTableName) => {
  if (!currentShardedSchemaSummary.value) return
  const sub = currentShardedSchemaSummary.value.subTableDetails.find(s => s.subTableName === subTableName)
  if (sub) {
    currentSchemaDiffList.value = sub.diffs || []
  }
}

// 数据核验明细
const openDataModal = (row) => {
  currentTable.value = row
  detailFilterStatus.value = 'ALL'
  detailSearchKeyword.value = ''
  dataModalVisible.value = true
  fetchTableDetails(1)
}

const fetchTableDetails = async (page = 1) => {
  detailCurrentPage.value = page
  if (!currentTable.value || !currentProgressId.value) return

  loadingDetails.value = true
  try {
    const res = await axios.get('/oceanbase-migrator/api/migration/verify-result/table-details', {
      params: {
        progressId: currentProgressId.value,
        tableName: currentTable.value.tableName,
        filterStatus: detailFilterStatus.value,
        searchKeyword: detailSearchKeyword.value,
        page: detailCurrentPage.value,
        pageSize: detailPageSize.value
      }
    })
    if (res.data && res.data.code === 200) {
      tableDetailList.value = res.data.data.list
      tableDetailStats.value = {
        total: res.data.data.total,
        totalCount: res.data.data.totalCount,
        diffCount: res.data.data.diffCount,
        matchCount: res.data.data.matchCount
      }
    }
  } catch (e) {
    ElMessage.error('获取数据核验明细失败: ' + e.message)
  } finally {
    loadingDetails.value = false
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
