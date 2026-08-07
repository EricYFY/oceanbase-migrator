<template>
  <div class="home-container" style="max-width: 1100px; margin: 40px auto; padding: 0 20px;">
    <div style="text-align: center; margin-bottom: 40px;">
      <h1 style="font-size: 28px; font-weight: 700; color: #303133; margin-bottom: 12px;">
        OceanBase 数据库迁移系统
      </h1>
      <p style="font-size: 15px; color: #606266;">
        选择您需要的迁移模式：支持基于客户维度预迁移校验的业务表迁移，以及原样全量直接迁移的技术表迁移
      </p>
    </div>

    <el-row :gutter="30">
      <!-- Card 1: 业务表迁移 -->
      <el-col :xs="24" :sm="12">
        <el-card shadow="hover" class="feature-card" @click="$router.push('/business-migration')" style="cursor: pointer; height: 100%; border-radius: 12px; transition: all 0.3s;">
          <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 16px;">
            <div style="width: 50px; height: 50px; border-radius: 10px; background-color: #ecf5ff; display: flex; align-items: center; justify-content: center;">
              <el-icon size="28" color="#409EFF"><Document /></el-icon>
            </div>
            <el-tag type="primary" effect="dark" round>批次校验</el-tag>
          </div>
          <h3 style="font-size: 20px; font-weight: 600; color: #303133; margin-bottom: 12px;">
            业务表迁移
          </h3>
          <p style="font-size: 14px; color: #606266; line-height: 1.6; min-height: 70px; margin-bottom: 20px;">
            支持上传客户名单文件，按客户批次提取业务数据。通过结构比对、临时表预迁移、抽样全量数据校验，确保数据零差错后提交正式库。
          </p>
          <el-button type="primary" size="large" style="width: 100%; border-radius: 8px;">
            进入业务表迁移 <el-icon class="el-icon--right"><Right /></el-icon>
          </el-button>
        </el-card>
      </el-col>

      <!-- Card 2: 技术表迁移 -->
      <el-col :xs="24" :sm="12">
        <el-card shadow="hover" class="feature-card" @click="$router.push('/tech-migration')" style="cursor: pointer; height: 100%; border-radius: 12px; transition: all 0.3s;">
          <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 16px;">
            <div style="width: 50px; height: 50px; border-radius: 10px; background-color: #f0f9eb; display: flex; align-items: center; justify-content: center;">
              <el-icon size="28" color="#67C23A"><Setting /></el-icon>
            </div>
            <el-tag type="success" effect="dark" round>直连免预迁移</el-tag>
          </div>
          <h3 style="font-size: 20px; font-weight: 600; color: #303133; margin-bottom: 12px;">
            技术表迁移
          </h3>
          <p style="font-size: 14px; color: #606266; line-height: 1.6; min-height: 70px; margin-bottom: 20px;">
            针对字典表、配置表等技术数据表。支持从源库全量勾选表、自动检测目标库是否存在及数据一致性对比，展示差异数据，并一键直连全量迁移。
          </p>
          <el-button type="success" size="large" style="width: 100%; border-radius: 8px;">
            进入技术表迁移 <el-icon class="el-icon--right"><Right /></el-icon>
          </el-button>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { Document, Setting, Right } from '@element-plus/icons-vue'
</script>

<style scoped>
.feature-card:hover {
  transform: translateY(-5px);
  box-shadow: 0 12px 24px rgba(0, 0, 0, 0.12) !important;
}
</style>
