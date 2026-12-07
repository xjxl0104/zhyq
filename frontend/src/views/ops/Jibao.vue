<template>
  <div class="jibao-embed-page">
    <div v-if="loading" class="jibao-loading" v-loading="true" element-loading-text="正在加载集包管理系统..." />
    <iframe
      ref="frameRef"
      class="jibao-iframe"
      src="/jibao/?embed=1"
      title="集包管理"
      allowtransparency="true"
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
  height: 100%;
  min-height: 640px;
  border-radius: inherit;
  overflow: hidden;
  background: transparent;
  border: 0;
}

.jibao-loading {
  position: absolute;
  inset: 0;
  z-index: 2;
  background: rgba(255, 255, 255, 0.56);
  backdrop-filter: blur(8px);
}

.jibao-iframe {
  width: 100%;
  height: 100%;
  border: 0;
  display: block;
  background: transparent;
}
</style>
