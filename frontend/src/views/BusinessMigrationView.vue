<template>
  <div style="max-width: 1200px; margin: 20px auto; padding: 0 20px;">
    <el-card class="box-card" shadow="hover">
      <template #header>
        <div style="display: flex; align-items: center; justify-content: space-between;">
          <span style="font-size: 18px; font-weight: 600; color: #303133;">📋 业务表迁移 (按客户批次/逻辑预迁移)</span>
          <el-button size="small" @click="$router.push('/')">返回首页</el-button>
        </div>
      </template>

      <el-steps :active="activeStep" align-center finish-status="success">
        <el-step title="导入客户" description="上传名单" />
        <el-step title="配置验证" description="源与目标表结构比对" />
        <el-step title="数据迁移" description="预迁移及校验" />
        <el-step title="正式迁移" description="完成迁移并清理" />
      </el-steps>
      
      <div class="step-content" style="margin-top: 30px;">
         <!-- Step 1: Upload -->
         <div v-if="activeStep === 0">
           <el-upload
             class="upload-demo"
             drag
             action="/oceanbase-migrator/api/customer/upload"
             :headers="uploadHeaders"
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
           
           <div v-if="taskId" class="success-message" style="margin-top: 20px;">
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

             <el-button type="primary" class="mt-4" style="margin-top: 20px;" @click="nextStep">下一步：配置校验</el-button>
           </div>
         </div>
         
         <!-- Step 2: Schema Diff -->
         <div v-if="activeStep === 1">
            <el-alert type="info" show-icon :closable="false" style="margin-bottom: 20px;">
              <template #title>
                <div style="display: flex; justify-content: space-between; align-items: center; width: 100%;">
                  <span>📋 当前关联客户批次：已解析 <strong>{{ totalCustomers }}</strong> 位客户 (任务ID: <code>{{ taskId }}</code>)</span>
                  <div>
                    <el-button size="small" type="primary" link @click="showCustomerListModal = true">查看客户号列表</el-button>
                    <el-button size="small" type="warning" link @click="activeStep = 0">重新上传名单</el-button>
                  </div>
                </div>
              </template>
            </el-alert>

            <el-form label-width="140px" class="mt-4">
              <el-form-item label="① 选择源表名称">
                <el-select v-model="tableName" placeholder="请选择源表" filterable style="width: 100%;" @change="onTableSelect">
                  <el-option 
                    v-for="table in sourceTables" 
                    :key="table" 
                    :label="migratedTables.includes(table) ? `${table} (已完成迁移)` : table" 
                    :value="table"
                  >
                    <div style="display: flex; justify-content: space-between; align-items: center; width: 100%;">
                      <span :style="{ fontWeight: migratedTables.includes(table) ? 'bold' : 'normal', color: migratedTables.includes(table) ? '#67C23A' : 'inherit' }">
                        {{ table }}
                        <el-tag v-if="table.toLowerCase() === 'tbsp_data'" type="warning" size="small" style="margin-left: 5px;">关联过滤表</el-tag>
                      </span>
                      <el-tag v-if="migratedTables.includes(table)" type="success" size="small" effect="dark">已迁移</el-tag>
                    </div>
                  </el-option>
                </el-select>
              </el-form-item>

              <el-form-item label="② 目标库分表设置" style="margin-top: 15px;">
                <el-switch
                  v-model="isSharded"
                  active-text="目标库开启 00~99 100分表模式"
                  inactive-text="单表模式"
                  @change="checkSchema"
                />
              </el-form-item>

              <el-form-item style="margin-top: 15px;">
                <el-button type="primary" @click="checkSchema" :loading="checking">校验表结构</el-button>
              </el-form-item>
            </el-form>
            
            <div v-if="schemaResult" class="mt-4">
              <el-alert
                v-if="tableName && tableName.toLowerCase() === 'tbsp_data'"
                title="⚡ 特殊业务表 [tbsp_data] 过滤提示：已自动开启 00~99 100分表模式，且系统仅通过 SERIAL_NO 关联 itsp_jnl 表精确抽取当前所选客户名单中的数据。"
                type="info"
                show-icon
                style="margin-bottom: 12px;"
                :closable="false" />
              <el-alert
                v-if="migratedTables.includes(tableName)"
                title="标注提示：当前选中的表在此任务 (批次) 中已完成过正式迁移！"
                type="success"
                show-icon
                style="margin-bottom: 12px;"
                :closable="false" />
              <el-alert
                v-if="schemaResult.canProceed"
                title="校验结果：表结构完全一致"
                type="success"
                show-icon />
              <el-alert
                v-else
                title="校验结果：存在表结构差异或目标表缺失。系统仍允许进行预迁移；若预迁移复制数据失败则无法执行正式迁移。"
                type="warning"
                show-icon />

              <div class="mt-4" style="display: flex; justify-content: space-between; align-items: center; margin-top: 15px;">
                <span style="font-weight: bold;">源表现有数据总量：{{ schemaResult.sourceDataCount }} 条</span>
                <el-button 
                  v-if="schemaResult.isSharded && (schemaResult.shardedMissingCount > 0 || schemaResult.shardedDiffCount > 0)"
                  type="success" 
                  size="small"
                  :loading="creatingSharded"
                  @click="createShardedTables">
                  ⚡ 一键在目标库创建全部 100 张分表 (00-99)
                </el-button>
              </div>
              
              <el-table :data="schemaResult.targetStatusList" border style="margin-top: 20px;">
                <el-table-column prop="tableName" label="目标表名" min-width="240">
                  <template #default="scope">
                    <span style="font-weight: 600;">{{ scope.row.tableName }}</span>
                    <el-tag v-if="scope.row.isSharded" size="small" type="success" effect="plain" style="margin-left: 8px;">100分表模式</el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="status" label="状态" width="150">
                  <template #default="scope">
                    <el-tag :type="getStatusType(scope.row.status)">{{ getStatusLabel(scope.row.status) }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="dataCount" label="现有数据量" width="120" />
                <el-table-column label="操作" min-width="220">
                  <template #default="scope">
                    <el-button 
                      v-if="['MISSING', 'DIFF_NO_DATA'].includes(scope.row.status) && !scope.row.isSharded" 
                      size="small" 
                      type="primary" 
                      @click="createTable(scope.row.tableName)">
                      {{ scope.row.status === 'MISSING' ? '创建表' : '删除并重建' }}
                    </el-button>
                    <el-button 
                      v-if="scope.row.isSharded && (scope.row.missingCount > 0 || scope.row.diffCount > 0)" 
                      size="small" 
                      type="success" 
                      :loading="creatingSharded"
                      @click="createShardedTables">
                      一键建表 (00-99)
                    </el-button>
                    <el-button
                      v-if="scope.row.status !== 'MISSING' && !scope.row.isSharded"
                      size="small"
                      :type="scope.row.status === 'MATCH' ? 'info' : 'warning'"
                      @click="openColumnDiffModal(scope.row)">
                      {{ scope.row.status === 'MATCH' ? '查看列结构' : '对比字段差异' }}
                    </el-button>
                    <span v-if="scope.row.status === 'DIFF_WITH_DATA'" style="color:red; font-size: 12px; margin-left: 8px;">需手动修复</span>
                  </template>
                </el-table-column>
              </el-table>

              <!-- 100 张分表全量明细列表 -->
              <div v-if="schemaResult.isSharded && schemaResult.shardedDetails" style="margin-top: 25px;">
                <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px;">
                  <h4 style="margin: 0; color: #303133;">
                    100 张目标分表详细校验结果 (00 ~ 99) 
                    <el-tag type="success" size="small" style="margin-left: 10px;">匹配: {{ schemaResult.shardedMatchCount }}</el-tag>
                    <el-tag type="danger" size="small" style="margin-left: 5px;">缺失: {{ schemaResult.shardedMissingCount }}</el-tag>
                    <el-tag type="warning" size="small" style="margin-left: 5px;">差异: {{ schemaResult.shardedDiffCount }}</el-tag>
                  </h4>
                  <el-radio-group v-model="shardedFilter" size="small">
                    <el-radio-button label="all">全部分表 (100)</el-radio-button>
                    <el-radio-button label="abnormalOnly">仅看未匹配/缺失</el-radio-button>
                  </el-radio-group>
                </div>
                <el-table :data="filteredShardedDetails" border max-height="350" style="width: 100%;">
                  <el-table-column prop="tableName" label="目标分表名" min-width="180" align="center" />
                  <el-table-column prop="status" label="结构校验状态" width="160" align="center">
                    <template #default="scope">
                      <el-tag :type="getStatusType(scope.row.status)">{{ getStatusLabel(scope.row.status) }}</el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column prop="dataCount" label="表内现有记录数" width="140" align="center" />
                  <el-table-column label="操作" width="180" align="center">
                    <template #default="scope">
                      <el-button size="small" type="primary" link v-if="scope.row.status !== 'MISSING'" @click="openColumnDiffModal(scope.row)">查看字段结构</el-button>
                      <el-button size="small" type="primary" link v-if="scope.row.status === 'MISSING'" @click="createTable(scope.row.tableName)">单独建表</el-button>
                    </template>
                  </el-table-column>
                </el-table>
              </div>

              <!-- 自动展开单表差异字段对比 -->
              <el-card 
                v-if="!schemaResult?.isSharded && schemaResult?.targetStatusList?.[0] && schemaResult.targetStatusList[0].status !== 'MISSING' && schemaResult.targetStatusList[0].status !== 'MATCH'" 
                class="mt-4" 
                style="border: 1px solid #e6a23c; margin-top: 20px;"
              >
                <template #header>
                  <div style="display: flex; justify-content: space-between; align-items: center;">
                    <span style="font-weight: bold; color: #e6a23c;">
                      ⚠️ 字段结构不一致对比明细 (源表: {{ schemaResult?.sourceTableName }} vs 目标表: {{ schemaResult?.targetStatusList?.[0]?.tableName }})
                    </span>
                  </div>
                </template>
                
                <div style="margin-bottom: 14px;">
                  <el-radio-group v-model="diffFilterType" size="small">
                    <el-radio-button label="all">全部字段 ({{ schemaResult?.targetStatusList?.[0]?.columnDiffs?.length || 0 }})</el-radio-button>
                    <el-radio-button label="diffOnly">仅看差异</el-radio-button>
                    <el-radio-button label="MATCH">完全一致 ({{ schemaResult?.targetStatusList?.[0]?.matchCount || 0 }})</el-radio-button>
                    <el-radio-button label="TYPE_DIFF">类型不一致 ({{ schemaResult?.targetStatusList?.[0]?.typeDiffCount || 0 }})</el-radio-button>
                    <el-radio-button label="SOURCE_ONLY">源表有目标表无 ({{ schemaResult?.targetStatusList?.[0]?.sourceOnlyCount || 0 }})</el-radio-button>
                    <el-radio-button label="TARGET_ONLY">源表无目标表有 ({{ schemaResult?.targetStatusList?.[0]?.targetOnlyCount || 0 }})</el-radio-button>
                  </el-radio-group>
                </div>

                <el-table
                  :data="getFilteredColumnDiffs(schemaResult?.targetStatusList?.[0])"
                  border
                  max-height="400"
                  :row-class-name="getDiffRowClassName"
                  style="width: 100%;"
                >
                  <el-table-column label="源表结构 (Source)" align="center">
                    <el-table-column prop="sourceColName" label="字段名" min-width="130">
                      <template #default="scope">
                        <span :style="scope.row.sourceColName === '-' ? 'color:#909399;' : 'font-weight:600;'">
                          {{ scope.row.sourceColName }}
                        </span>
                      </template>
                    </el-table-column>
                    <el-table-column prop="sourceColType" label="字段类型" min-width="120">
                      <template #default="scope">
                        <span :style="scope.row.sourceColType === '-' ? 'color:#909399;' : 'color:#409EFF; font-family:monospace;'">
                          {{ scope.row.sourceColType }}
                        </span>
                      </template>
                    </el-table-column>
                  </el-table-column>

                  <el-table-column label="对比状态" align="center" width="140">
                    <template #default="scope">
                      <el-tag v-if="scope.row.diffType === 'MATCH'" type="success" effect="light">一致</el-tag>
                      <el-tag v-else-if="scope.row.diffType === 'TYPE_DIFF'" type="warning" effect="dark">类型不一致</el-tag>
                      <el-tag v-else-if="scope.row.diffType === 'SOURCE_ONLY'" type="danger" effect="dark">源表有 / 目标表无</el-tag>
                      <el-tag v-else-if="scope.row.diffType === 'TARGET_ONLY'" type="info" effect="dark">源表无 / 目标表有</el-tag>
                    </template>
                  </el-table-column>

                  <el-table-column label="目标表结构 (Target)" align="center">
                    <el-table-column prop="targetColName" label="字段名" min-width="130">
                      <template #default="scope">
                        <span :style="scope.row.targetColName === '-' ? 'color:#909399;' : 'font-weight:600;'">
                          {{ scope.row.targetColName }}
                        </span>
                      </template>
                    </el-table-column>
                    <el-table-column prop="targetColType" label="字段类型" min-width="120">
                      <template #default="scope">
                        <span :style="scope.row.targetColType === '-' ? 'color:#909399;' : 'color:#67C23A; font-family:monospace;'">
                          {{ scope.row.targetColType }}
                        </span>
                      </template>
                    </el-table-column>
                  </el-table-column>
                </el-table>
              </el-card>
             
             <el-button 
               type="primary" 
               class="mt-4" 
               style="margin-top: 20px;"
               @click="nextStep">
               下一步：预迁移 ➔
             </el-button>
           </div>
         </div>
         
         <!-- Step 3: Temp Migration & Verify -->
         <div v-if="activeStep === 2">
           <div v-if="!tempPrefix">
             <el-button type="primary" @click="startTempMigration" :loading="migrating">开始预迁移</el-button>
             <p class="mt-2 text-gray" style="color: #909399; margin-top: 8px;">将源数据复制到目标端临时表中，不影响正式业务</p>
             <el-alert 
                v-if="tempErrorMsg" 
                :title="'预迁移失败，无法进行正式迁移！错误原因：' + tempErrorMsg" 
                type="error" 
                show-icon 
                style="margin-top: 15px;" 
                :closable="false" />
           </div>
           
           <div v-else>
             <el-alert title="预迁移完成，准备校验数据" type="success" show-icon />
             
             <el-form label-width="120px" class="mt-4" v-if="schemaResult" style="margin-top: 20px;">
               <el-form-item label="附加校验字段">
                 <el-select v-model="verifyFields" multiple filterable placeholder="请选择需要对比的字段 (可多选，选填)" style="width: 100%; max-width: 500px;">
                   <el-option v-for="col in schemaResult.sourceColumns" :key="col.COLUMN_NAME" :label="col.COLUMN_NAME" :value="col.COLUMN_NAME" />
                 </el-select>
               </el-form-item>
             </el-form>

             <el-button type="primary" class="mt-4" @click="verifyMigration" :loading="verifying">执行数据校验</el-button>
           </div>
           
           <div v-if="verifyResult" class="mt-4" style="margin-top: 20px;">
             <h3>校验报告</h3>
             <el-descriptions border :column="2" style="margin-top: 15px;">
               <el-descriptions-item label="源表客户数据总量">{{ verifyResult.sourceTotal }}</el-descriptions-item>
               <el-descriptions-item label="临时表数据总量">{{ verifyResult.targetTotal }}</el-descriptions-item>
               <el-descriptions-item label="总量对比">
                 <el-tag :type="verifyResult.isTotalMatch ? 'success' : 'danger'">
                   {{ verifyResult.isTotalMatch ? '一致' : '不一致' }}
                 </el-tag>
               </el-descriptions-item>
               <el-descriptions-item label="全量客户比对">
                 <el-tag :type="verifyResult.sampleMatch ? 'success' : 'danger'">
                   {{ verifyResult.sampleMatch ? '全量客户完全一致' : '存在差异' }}
                 </el-tag>
               </el-descriptions-item>
             </el-descriptions>
             
             <div style="display: flex; justify-content: space-between; align-items: center; margin-top: 25px; margin-bottom: 12px; flex-wrap: wrap; gap: 10px;">
               <h4 style="margin: 0; display: flex; align-items: center; gap: 8px;">
                 <span>{{ verifyResult.hasCustNo ? '全量客户数据明细对比 (包含本次任务中所有的客户)' : '全表数据明细对比' }}</span>
               </h4>
               <div style="display: flex; align-items: center; gap: 12px;">
                 <el-radio-group v-model="sampleFilterStatus" size="small" @change="samplePage = 1">
                   <el-radio-button label="ALL">全部 ({{ sampleTotalCount }})</el-radio-button>
                   <el-radio-button label="DIFF_ONLY">
                     <span style="color: #F56C6C; font-weight: bold;">仅看不一致 ({{ sampleDiffCount }})</span>
                   </el-radio-button>
                   <el-radio-button label="MATCH_ONLY">
                     <span style="color: #67C23A;">仅看一致 ({{ sampleMatchCount }})</span>
                   </el-radio-button>
                 </el-radio-group>
                 <el-input
                   v-model="sampleSearchKeyword"
                   placeholder="搜索客户号 / 关联键"
                   size="small"
                   clearable
                   style="width: 200px;"
                   @input="samplePage = 1"
                 >
                   <template #prefix>
                     <el-icon><Search /></el-icon>
                   </template>
                 </el-input>
               </div>
             </div>

             <el-table :data="paginatedSampleDetails" border class="mt-2" style="width: 100%;">
               <el-table-column prop="custNo" label="客户号 / 关联键" width="180" align="center" />
               <el-table-column label="源库数据 (JSON)">
                 <template #default="scope">
                   <pre style="margin: 0; font-size: 12px; white-space: pre-wrap; max-height: 150px; overflow-y: auto;">{{ JSON.stringify(scope.row.sourceData, null, 2) }}</pre>
                 </template>
               </el-table-column>
               <el-table-column label="目标临时库数据 (JSON)">
                 <template #default="scope">
                   <pre style="margin: 0; font-size: 12px; white-space: pre-wrap; max-height: 150px; overflow-y: auto;">{{ JSON.stringify(scope.row.targetData, null, 2) }}</pre>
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
             <div style="display: flex; justify-content: flex-end; margin-top: 10px;" v-if="filteredSampleDetails.length > 0">
               <el-pagination
                 v-model:current-page="samplePage"
                 v-model:page-size="samplePageSize"
                 :page-sizes="[10, 20, 50, 100]"
                 layout="total, sizes, prev, pager, next, jumper"
                 :total="filteredSampleDetails.length"
               />
             </div>
             
             <div style="display: flex; justify-content: space-between; align-items: center; margin-top: 25px; margin-bottom: 12px; flex-wrap: wrap; gap: 10px;">
                <h4 style="margin: 0;">全量聚合校验详情 (针对数值字段)</h4>
                <div style="display: flex; align-items: center; gap: 12px;">
                  <el-radio-group v-model="reportFilterStatus" size="small">
                    <el-radio-button label="ALL">全部 ({{ verifyResult.detailedReport ? verifyResult.detailedReport.length : 0 }})</el-radio-button>
                    <el-radio-button label="DIFF_ONLY">
                      <span style="color: #F56C6C; font-weight: bold;">仅看不一致 ({{ verifyResult.detailedReport ? verifyResult.detailedReport.filter(r => !r.match).length : 0 }})</span>
                    </el-radio-button>
                    <el-radio-button label="MATCH_ONLY">
                      <span style="color: #67C23A;">仅看一致 ({{ verifyResult.detailedReport ? verifyResult.detailedReport.filter(r => r.match).length : 0 }})</span>
                    </el-radio-button>
                  </el-radio-group>
                  <el-input
                    v-model="reportSearchKeyword"
                    placeholder="搜索客户号"
                    size="small"
                    clearable
                    style="width: 200px;"
                  >
                    <template #prefix>
                      <el-icon><Search /></el-icon>
                    </template>
                  </el-input>
                </div>
              </div>

              <el-table :data="filteredDetailedReport" border class="mt-2" max-height="400">
               <el-table-column prop="custNo" label="客户号" fixed width="150" align="center" />
               <el-table-column label="数据条数" align="center" width="150">
                 <template #default="scope">
                   <div>源: {{scope.row.sourceCount}}</div>
                   <div>标: {{scope.row.targetCount}}</div>
                 </template>
               </el-table-column>
               <el-table-column v-for="col in verifyResult.numericCols" :key="col" :label="col + ' (AVG/MAX/MIN)'" align="center" width="250">
                 <template #default="scope">
                   <div v-if="scope.row.metrics[col]">
                     <div :style="{color: scope.row.metrics[col].match === 'true' ? 'green' : 'red'}">
                       源: {{scope.row.metrics[col].sourceAvg}} / {{scope.row.metrics[col].sourceMax}} / {{scope.row.metrics[col].sourceMin}}
                     </div>
                     <div :style="{color: scope.row.metrics[col].match === 'true' ? 'green' : 'red'}">
                       标: {{scope.row.metrics[col].targetAvg}} / {{scope.row.metrics[col].targetMax}} / {{scope.row.metrics[col].targetMin}}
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
               style="margin-top: 20px;"
               @click="nextStep" 
               :disabled="!verifyResult.isTotalMatch || !verifyResult.allMatch || !verifyResult.sampleMatch">
               确认无误，下一步
             </el-button>
             <el-button
               type="danger"
               class="mt-4"
               style="margin-left: 20px; margin-top: 20px;"
               @click="cleanupAndReset"
               :loading="cleaningUp">
               放弃本次迁移 (删除临时表并回到首页)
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
               <el-button type="success" size="large" @click="migrateAnotherTableSameBatch">同一批客户迁移其他表</el-button>
               <el-button type="primary" size="large" style="margin-left: 15px;" @click="reset">发起新任务 (重新录入客户)</el-button>
             </template>
           </el-result>
           <div v-else class="text-center" style="text-align: center; padding: 20px 0;">
             <el-alert title="最终确认，即将把临时表数据合并入正式表！" type="warning" show-icon :closable="false" />
             <el-button type="danger" size="large" class="mt-4" style="margin-top: 20px;" @click="commitMigration" :loading="committing">
               执行正式迁移
             </el-button>
           </div>
         </div>
      </div>
    </el-card>

    <el-dialog v-model="showProgress" title="任务执行中" width="500px" :close-on-click-modal="false" :show-close="false">
      <div style="text-align: center; padding: 20px 0;">
        <el-progress type="circle" :percentage="currentProgress" :status="currentProgress === 100 ? 'success' : ''"></el-progress>
        <div style="margin-top: 20px; color: #606266;">{{ currentMessage }}</div>
      </div>
    </el-dialog>

    <!-- 对比列结构明细 Modal -->
    <el-dialog v-model="showColumnDiffModal" title="对比列结构明细" width="750px">
      <div v-if="currentDiffTable">
        <div style="margin-bottom: 12px; font-weight: bold; color: #409EFF;">
          目标表：{{ currentDiffTable.tableName }}
        </div>
        <el-table :data="getFilteredColumnDiffs(currentDiffTable)" border max-height="400" :row-class-name="getDiffRowClassName">
          <el-table-column label="源表结构 (Source)" align="center">
            <el-table-column prop="sourceColName" label="字段名" min-width="130">
              <template #default="scope">
                <span :style="scope.row.sourceColName === '-' ? 'color:#909399;' : 'font-weight:600;'">
                  {{ scope.row.sourceColName }}
                </span>
              </template>
            </el-table-column>
            <el-table-column prop="sourceColType" label="字段类型" min-width="120">
              <template #default="scope">
                <span :style="scope.row.sourceColType === '-' ? 'color:#909399;' : 'color:#409EFF; font-family:monospace;'">
                  {{ scope.row.sourceColType }}
                </span>
              </template>
            </el-table-column>
          </el-table-column>

          <el-table-column label="对比状态" align="center" width="140">
            <template #default="scope">
              <el-tag v-if="scope.row.diffType === 'MATCH'" type="success" effect="light">一致</el-tag>
              <el-tag v-else-if="scope.row.diffType === 'TYPE_DIFF'" type="warning" effect="dark">类型不一致</el-tag>
              <el-tag v-else-if="scope.row.diffType === 'SOURCE_ONLY'" type="danger" effect="dark">源表有 / 目标表无</el-tag>
              <el-tag v-else-if="scope.row.diffType === 'TARGET_ONLY'" type="info" effect="dark">源表无 / 目标表有</el-tag>
            </template>
          </el-table-column>

          <el-table-column label="目标表结构 (Target)" align="center">
            <el-table-column prop="targetColName" label="字段名" min-width="130">
              <template #default="scope">
                <span :style="scope.row.targetColName === '-' ? 'color:#909399;' : 'font-weight:600;'">
                  {{ scope.row.targetColName }}
                </span>
              </template>
            </el-table-column>
            <el-table-column prop="targetColType" label="字段类型" min-width="120">
              <template #default="scope">
                <span :style="scope.row.targetColType === '-' ? 'color:#909399;' : 'color:#67C23A; font-family:monospace;'">
                  {{ scope.row.targetColType }}
                </span>
              </template>
            </el-table-column>
          </el-table-column>
        </el-table>
      </div>
      <template #footer>
        <el-button type="primary" @click="showColumnDiffModal = false">关 闭</el-button>
      </template>
    </el-dialog>

    <!-- 客户号列表查看 Modal -->
    <el-dialog v-model="showCustomerListModal" title="👥 导入客户名单详情" width="800px" destroy-on-close>
      <div style="background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 12px 18px; margin-bottom: 16px; display: flex; justify-content: space-between; align-items: center;">
        <div style="display: flex; align-items: center; gap: 15px;">
          <span style="font-size: 14px; color: #475569;">
            任务批次: <code style="color: #3b82f6; font-weight: 600; font-size: 13px;">{{ taskId }}</code>
          </span>
          <el-tag type="success" size="small" effect="plain" style="font-weight: 600;">
            共解析 {{ totalCustomers }} 位客户
          </el-tag>
        </div>
        <span style="font-size: 12px; color: #94a3b8;">每批次建议 5000 客户左右</span>
      </div>

      <el-table :data="customerList" border style="width: 100%;" max-height="450">
        <el-table-column type="index" label="序号" width="90" align="center" />
        <el-table-column prop="cust_no" label="客户号 (CUST_NO)" align="center">
          <template #default="scope">
            <span style="font-family: monospace; font-size: 15px; font-weight: 600; color: #1e293b; letter-spacing: 0.5px;">
              {{ scope.row.cust_no || scope.row }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="状态 / 归属" width="160" align="center">
          <template #default>
            <el-tag size="small" type="info">待迁移/校验批次</el-tag>
          </template>
        </el-table-column>
      </el-table>
      <div style="display: flex; justify-content: flex-end; margin-top: 18px;">
        <el-pagination
          v-model:current-page="currentPage"
          v-model:page-size="pageSize"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next, jumper"
          :total="totalCustomers"
          @size-change="handleSizeChange"
          @current-change="handleCurrentChange"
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

const showCustomerListModal = ref(false)
const isSharded = ref(false)
const creatingSharded = ref(false)
const shardedFilter = ref('all')
const currentDiffTable = ref(null)
const showColumnDiffModal = ref(false)
const diffFilterType = ref('all')
const sourceTables = ref([])
const verifyFields = ref([])
const activeStep = ref(0)
const taskId = ref('')
const totalCustomers = ref(0)
const customerList = ref([])
const currentPage = ref(1)
const pageSize = ref(10)

const uploadHeaders = computed(() => {
  const envId = localStorage.getItem('X-Env-ID') || 'DEFAULT'
  return {
    'X-Env-ID': envId
  }
})

const tableName = ref('')
const checking = ref(false)
const schemaResult = ref(null)

const showProgress = ref(false)
const currentProgress = ref(0)
const currentMessage = ref('')
let pollTimer = null

const tempErrorMsg = ref('')
const migratedTables = ref([])

const migrating = ref(false)
const tempPrefix = ref('')

const verifying = ref(false)
const verifyResult = ref(null)
const samplePage = ref(1)
const samplePageSize = ref(10)
const sampleFilterStatus = ref('ALL') // 'ALL', 'DIFF_ONLY', 'MATCH_ONLY'
const sampleSearchKeyword = ref('')

const reportFilterStatus = ref('ALL') // 'ALL', 'DIFF_ONLY', 'MATCH_ONLY'
const reportSearchKeyword = ref('')

const sampleTotalCount = computed(() => {
  if (!verifyResult.value || !verifyResult.value.sampleDetails) return 0
  return verifyResult.value.sampleDetails.length
})

const sampleDiffCount = computed(() => {
  if (!verifyResult.value || !verifyResult.value.sampleDetails) return 0
  return verifyResult.value.sampleDetails.filter(i => !i.match).length
})

const sampleMatchCount = computed(() => {
  if (!verifyResult.value || !verifyResult.value.sampleDetails) return 0
  return verifyResult.value.sampleDetails.filter(i => i.match).length
})

const filteredSampleDetails = computed(() => {
  if (!verifyResult.value || !verifyResult.value.sampleDetails) return []
  return verifyResult.value.sampleDetails.filter(item => {
    if (sampleFilterStatus.value === 'DIFF_ONLY' && item.match) return false
    if (sampleFilterStatus.value === 'MATCH_ONLY' && !item.match) return false
    if (sampleSearchKeyword.value && sampleSearchKeyword.value.trim() !== '') {
      const kw = sampleSearchKeyword.value.trim().toLowerCase()
      const custNoStr = String(item.custNo || '').toLowerCase()
      if (!custNoStr.includes(kw)) return false
    }
    return true
  })
})

const paginatedSampleDetails = computed(() => {
  const start = (samplePage.value - 1) * samplePageSize.value
  return filteredSampleDetails.value.slice(start, start + samplePageSize.value)
})

const filteredDetailedReport = computed(() => {
  if (!verifyResult.value || !verifyResult.value.detailedReport) return []
  return verifyResult.value.detailedReport.filter(item => {
    if (reportFilterStatus.value === 'DIFF_ONLY' && item.match) return false
    if (reportFilterStatus.value === 'MATCH_ONLY' && !item.match) return false
    if (reportSearchKeyword.value && reportSearchKeyword.value.trim() !== '') {
      const kw = reportSearchKeyword.value.trim().toLowerCase()
      const custNoStr = String(item.custNo || '').toLowerCase()
      if (!custNoStr.includes(kw)) return false
    }
    return true
  })
})

const committing = ref(false)
const commitSuccess = ref(false)
const cleaningUp = ref(false)

const startPolling = (progressId, onSuccess, onError, onFinally) => {
  showProgress.value = true
  currentProgress.value = 0
  currentMessage.value = '正在初始化任务...'
  
  if (pollTimer) clearInterval(pollTimer)
  
  pollTimer = setInterval(async () => {
    try {
      const res = await axios.get('/oceanbase-migrator/api/migration/progress', {
        params: { progressId }
      })
      if (res.data.code === 200) {
        const info = res.data.data
        currentProgress.value = info.percentage
        currentMessage.value = info.message
        
        if (info.status === 'SUCCESS') {
          stopPolling()
          if (onSuccess) onSuccess(info.resultData)
          if (onFinally) onFinally()
        } else if (info.status === 'FAILED') {
          stopPolling()
          if (onError) onError(info.message)
          if (onFinally) onFinally()
        }
      }
    } catch (e) {
      console.error('Polling error:', e)
    }
  }, 1000)
}

const stopPolling = () => {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
  showProgress.value = false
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
    const res = await axios.get('/oceanbase-migrator/api/customer/list', {
      params: {
        taskId: taskId.value,
        page: currentPage.value,
        size: pageSize.value
      }
    })
    if (res.data.code === 200) {
      customerList.value = res.data.data.list.map(c => ({ cust_no: c }))
    }
  } catch (e) {
    ElMessage.error('获取客户列表失败')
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
  totalCustomers.value = 0
  customerList.value = []
  tableName.value = ''
  schemaResult.value = null
  tempPrefix.value = ''
  verifyFields.value = []
  verifyResult.value = null
  commitSuccess.value = false
  tempErrorMsg.value = ''
  migratedTables.value = []
}

const fetchMigratedTables = async () => {
  if (!taskId.value) return
  try {
    const res = await axios.get('/oceanbase-migrator/api/migration/migrated-tables', {
      params: { taskId: taskId.value }
    })
    if (res.data.code === 200) {
      migratedTables.value = res.data.data || []
    }
  } catch (e) {}
}

const migrateAnotherTableSameBatch = () => {
  activeStep.value = 1
  tableName.value = ''
  schemaResult.value = null
  tempPrefix.value = ''
  verifyFields.value = []
  verifyResult.value = null
  commitSuccess.value = false
  tempErrorMsg.value = ''
  fetchMigratedTables()
  ElMessage.info('已保留当前客户批次，请选择需要迁移的下一张表')
}

const filteredShardedDetails = computed(() => {
  if (!schemaResult.value || !schemaResult.value.shardedDetails) return []
  if (shardedFilter.value === 'abnormalOnly') {
    return schemaResult.value.shardedDetails.filter(item => item.status !== 'MATCH')
  }
  return schemaResult.value.shardedDetails
})

const createShardedTables = async () => {
  if (!tableName.value) return
  creatingSharded.value = true
  try {
    const res = await axios.post('/oceanbase-migrator/api/migration/batch-create-sharded-tables', null, {
      params: { sourceTableName: tableName.value }
    })
    if (res.data.code === 200) {
      ElMessage.success('已成功在目标库创建全部 100 张分表 (00-99)！')
      checkSchema()
    } else {
      ElMessage.error(res.data.message || '一键创建分表失败')
    }
  } catch (e) {
    ElMessage.error('一键创建分表请求失败')
  } finally {
    creatingSharded.value = false
  }
}

const openColumnDiffModal = (row) => {
  if (!row) return
  currentDiffTable.value = row
  diffFilterType.value = 'all'
  showColumnDiffModal.value = true
}

const getFilteredColumnDiffs = (tableInfo) => {
  if (!tableInfo || !tableInfo.columnDiffs) return []
  let list = tableInfo.columnDiffs
  if (diffFilterType.value === 'diffOnly') {
    return list.filter(item => item && item.diffType !== 'MATCH')
  }
  if (diffFilterType.value !== 'all') {
    return list.filter(item => item && item.diffType === diffFilterType.value)
  }
  return [...list].sort((a, b) => {
    if (!a || !b) return 0
    if (a.diffType !== 'MATCH' && b.diffType === 'MATCH') return -1
    if (a.diffType === 'MATCH' && b.diffType !== 'MATCH') return 1
    return 0
  })
}

const getDiffRowClassName = ({ row }) => {
  if (!row) return ''
  if (row.diffType === 'TYPE_DIFF') return 'row-warning'
  if (row.diffType === 'SOURCE_ONLY') return 'row-danger'
  if (row.diffType === 'TARGET_ONLY') return 'row-info'
  return ''
}

const onTableSelect = (val) => {
  if (val && val.toLowerCase() === 'tbsp_data') {
    isSharded.value = true
    ElMessage.info('已自动为特殊业务表 tbsp_data 开启 00~99 分表模式')
  }
  checkSchema()
}

const checkSchema = async () => {
  if (!tableName.value) {
    ElMessage.warning('请先选择源表')
    return
  }
  checking.value = true
  try {
    const res = await axios.get(`/oceanbase-migrator/api/migration/check-schema`, {
      params: { tableName: tableName.value, taskId: taskId.value, isSharded: isSharded.value }
    })
    if (res.data.code === 200) {
      schemaResult.value = res.data.data
      ElMessage.success('表结构校验完成')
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

const startTempMigration = async () => {
  migrating.value = true
  tempErrorMsg.value = ''
  try {
    const res = await axios.post(`/oceanbase-migrator/api/migration/start-temp`, null, {
      params: { taskId: taskId.value, tableName: tableName.value, isSharded: isSharded.value }
    })
    if (res.data.code === 200) {
      startPolling(res.data.data, (resultData) => {
        tempPrefix.value = resultData
        ElMessage.success('预迁移成功')
      }, (errMsg) => {
        tempErrorMsg.value = errMsg
        ElMessage.error(errMsg)
      }, () => {
        migrating.value = false
      })
    } else {
      tempErrorMsg.value = res.data.message
      ElMessage.error(res.data.message)
      migrating.value = false
    }
  } catch (e) {
    tempErrorMsg.value = e.message || '预迁移请求失败'
    ElMessage.error('预迁移请求失败')
    migrating.value = false
  }
}

const verifyMigration = async () => {
  verifying.value = true
  try {
    const res = await axios.get(`/oceanbase-migrator/api/migration/verify`, {
      params: { 
        taskId: taskId.value, 
        tableName: tableName.value, 
        tempPrefix: tempPrefix.value, 
        verifyFields: verifyFields.value.join(','),
        isSharded: isSharded.value
      }
    })
    if (res.data.code === 200) {
      startPolling(res.data.data, (resultData) => {
        verifyResult.value = resultData
        ElMessage.success('校验完成')
      }, (errMsg) => {
        ElMessage.error(errMsg)
      }, () => {
        verifying.value = false
      })
    } else {
      ElMessage.error(res.data.message)
      verifying.value = false
    }
  } catch (e) {
    ElMessage.error('校验请求失败')
    verifying.value = false
  }
}

const commitMigration = async () => {
  committing.value = true
  try {
    const res = await axios.post(`/oceanbase-migrator/api/migration/commit`, null, {
      params: { taskId: taskId.value, tableName: tableName.value, tempPrefix: tempPrefix.value, isSharded: isSharded.value }
    })
    if (res.data.code === 200) {
      startPolling(res.data.data, () => {
        commitSuccess.value = true
        if (!migratedTables.value.includes(tableName.value)) {
          migratedTables.value.push(tableName.value)
        }
        ElMessage.success('正式迁移完成！')
      }, (errMsg) => {
        ElMessage.error(errMsg)
      }, () => {
        committing.value = false
      })
    } else {
      ElMessage.error(res.data.message)
      committing.value = false
    }
  } catch (e) {
    ElMessage.error('正式迁移失败')
    committing.value = false
  }
}

const cleanupAndReset = async () => {
  cleaningUp.value = true
  try {
    const res = await axios.post(`/oceanbase-migrator/api/migration/cleanup-temp`, null, {
      params: { tempPrefix: tempPrefix.value }
    })
    if (res.data.code === 200) {
      ElMessage.success('放弃迁移，已清理临时表')
      reset()
    } else {
      ElMessage.error(res.data.message || '清理临时表失败')
    }
  } catch (e) {
    ElMessage.error('请求失败')
  } finally {
    cleaningUp.value = false
  }
}
</script>

<style scoped>
.mt-4 { margin-top: 1rem; }
.mb-4 { margin-bottom: 1rem; }
:deep(.row-warning) {
  background-color: #fdf6ec !important;
}
:deep(.row-danger) {
  background-color: #fef0f0 !important;
}
:deep(.row-info) {
  background-color: #f4f4f5 !important;
}
</style>
