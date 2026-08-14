<template>
  <div class="home-container" style="max-width: 1100px; margin: 40px auto; padding: 0 20px;">
    <div style="text-align: center; margin-bottom: 40px;">
      <h1 style="font-size: 28px; font-weight: 700; color: #303133; margin-bottom: 12px;">
        OceanBase 数据库迁移系统
      </h1>
      <p style="font-size: 15px; color: #606266;">
        选择您需要的迁移与核验模式：支持业务表预迁移校验、技术表直连迁移，以及全库/多表迁移结果核验
      </p>
    </div>

    <el-row :gutter="24">
      <!-- Card 1: 业务表迁移 -->
      <el-col :xs="24" :sm="8">
        <el-card shadow="hover" class="feature-card" @click="$router.push('/business-migration')" style="cursor: pointer; height: 100%; border-radius: 12px; transition: all 0.3s;">
          <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 16px;">
            <div style="width: 50px; height: 50px; border-radius: 10px; background-color: #ecf5ff; display: flex; align-items: center; justify-content: center;">
              <el-icon size="28" color="#409EFF"><Document /></el-icon>
            </div>
            <el-tag type="primary" effect="dark" round>批次预迁移</el-tag>
          </div>
          <h3 style="font-size: 18px; font-weight: 600; color: #303133; margin-bottom: 12px;">
            业务表迁移
          </h3>
          <p style="font-size: 13px; color: #606266; line-height: 1.6; min-height: 70px; margin-bottom: 20px;">
            支持上传客户名单，按客户批次提取业务数据。通过结构比对、临时表预迁移、数据校验后正式合并。
          </p>
          <el-button type="primary" size="default" style="width: 100%; border-radius: 8px;">
            进入业务表迁移 <el-icon class="el-icon--right"><Right /></el-icon>
          </el-button>
        </el-card>
      </el-col>

      <!-- Card 2: 技术表迁移 -->
      <el-col :xs="24" :sm="8">
        <el-card shadow="hover" class="feature-card" @click="$router.push('/tech-migration')" style="cursor: pointer; height: 100%; border-radius: 12px; transition: all 0.3s;">
          <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 16px;">
            <div style="width: 50px; height: 50px; border-radius: 10px; background-color: #f0f9eb; display: flex; align-items: center; justify-content: center;">
              <el-icon size="28" color="#67C23A"><Setting /></el-icon>
            </div>
            <el-tag type="success" effect="dark" round>直连全量迁移</el-tag>
          </div>
          <h3 style="font-size: 18px; font-weight: 600; color: #303133; margin-bottom: 12px;">
            技术表迁移
          </h3>
          <p style="font-size: 13px; color: #606266; line-height: 1.6; min-height: 70px; margin-bottom: 20px;">
            针对字典表、配置表等技术数据表。支持从源库全量勾选表、自动检测目标库结构与差异并直连迁移。
          </p>
          <el-button type="success" size="default" style="width: 100%; border-radius: 8px;">
            进入技术表迁移 <el-icon class="el-icon--right"><Right /></el-icon>
          </el-button>
        </el-card>
      </el-col>

      <!-- Card 3: 校验迁移结果 -->
      <el-col :xs="24" :sm="8">
        <el-card shadow="hover" class="feature-card" @click="$router.push('/verify-migration')" style="cursor: pointer; height: 100%; border-radius: 12px; transition: all 0.3s;">
          <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 16px;">
            <div style="width: 50px; height: 50px; border-radius: 10px; background-color: #fdf6ec; display: flex; align-items: center; justify-content: center;">
              <el-icon size="28" color="#E6A23C"><Search /></el-icon>
            </div>
            <el-tag type="warning" effect="dark" round>多表精准核验</el-tag>
          </div>
          <h3 style="font-size: 18px; font-weight: 600; color: #303133; margin-bottom: 12px;">
            校验迁移结果
          </h3>
          <p style="font-size: 13px; color: #606266; line-height: 1.6; min-height: 70px; margin-bottom: 20px;">
            导入客户名单批量多选业务表，深度核对结构差异及客户逐行数据（支持 tbsp_data 100分表及流水关联）。
          </p>
          <el-button type="warning" size="default" style="width: 100%; border-radius: 8px;">
            进入迁移结果校验 <el-icon class="el-icon--right"><Right /></el-icon>
          </el-button>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { Document, Setting, Search, Right } from '@element-plus/icons-vue'
</script>

<style scoped>
.feature-card:hover {
  transform: translateY(-5px);
  box-shadow: 0 12px 24px rgba(0, 0, 0, 0.12) !important;
}
</style>
