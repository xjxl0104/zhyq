<template>
  <web-view :src="url" />
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
// 三维孪生直接复用网站已公开的预览页（无需登录）；小程序后台须把 dipark.tech 配为业务域名。
import { TWIN_URL } from '../store'

const url = TWIN_URL
</script>
