<template>
  <div class="jibao-embed-page">
    <div v-if="loading" class="jibao-loading" v-loading="true" element-loading-text="正在加载集包管理系统..." />
    <iframe
      ref="frameRef"
      class="jibao-iframe"
      src="/jibao/?embed=1"
      title="集包管理"
      @load="loading = false"
    />
  </div>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import { useRouter } from 'vue-router'

const router = useRouter()
const frameRef = ref(null)
const loading = ref(true)

function onFrameMessage(event) {
  if (event.origin !== window.location.origin) return
  if (event.data && event.data.type === 'jibao-unauthorized') {
    localStorage.removeItem('zhyq_token')
    router.replace('/login')
  }
}

onMounted(() => {
  window.addEventListener('message', onFrameMessage)
})

onBeforeUnmount(() => {
  window.removeEventListener('message', onFrameMessage)
})
</script>

<style scoped>
.jibao-embed-page {
  position: relative;
  width: 100%;
  height: calc(100vh - 104px);
  min-height: 640px;
  border-radius: 12px;
  overflow: hidden;
  background: #f5f7fa;
  border: 1px solid rgba(15, 23, 42, 0.08);
}

.jibao-loading {
  position: absolute;
  inset: 0;
  z-index: 2;
  background: rgba(245, 247, 250, 0.9);
}

.jibao-iframe {
  width: 100%;
  height: 100%;
  border: 0;
  display: block;
}
</style>
