<template>
  <div class="yaoshi-embed-page">
    <div class="yaoshi-bar">
      <span>曜石智能 · 租赁板块（独立系统，使用其自己的账号登录）</span>
      <el-button link type="primary" @click="openNew"><el-icon><TopRight /></el-icon>新窗口打开</el-button>
    </div>
    <div v-if="loading" class="yaoshi-loading" v-loading="true" element-loading-text="正在加载曜石租赁系统..." />
    <iframe class="yaoshi-iframe" :src="YAOSHI_URL" title="曜石租赁" referrerpolicy="no-referrer" @load="loading = false" />
  </div>
</template>

<script setup>
import { ref } from 'vue'

// 曜石智能（Yaoshi Technology）租赁公司系统，worland 仓库，部署在 rent.vvaix.com，账号体系独立。
const YAOSHI_URL = 'https://rent.vvaix.com/'
const loading = ref(true)

function openNew() {
  window.open(YAOSHI_URL, '_blank', 'noopener')
}
</script>

<style scoped>
.yaoshi-embed-page {
  position: relative;
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 640px;
}
.yaoshi-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 4px 8px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.yaoshi-loading { position: absolute; inset: 32px 0 0; z-index: 1; }
.yaoshi-iframe {
  flex: 1;
  width: 100%;
  border: 0;
  border-radius: 8px;
  background: #fff;
}
</style>
