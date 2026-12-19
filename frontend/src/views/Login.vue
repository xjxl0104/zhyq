<template>
  <div class="login-page">
    <GrainientBg class="login-aurora" />
    <div class="login-grid" aria-hidden="true" />
    <div class="login-orb orb-a" aria-hidden="true" />
    <div class="login-orb orb-b" aria-hidden="true" />

    <div class="login-stage">
      <div class="login-shell">
        <!-- 左侧：前沿智慧园区空间品牌展示 -->
        <section class="hero-pane" aria-label="智慧园区概览">
          <div class="hero-top">
            <img class="hero-logo" src="@/assets/brand/dipark.svg" alt="DIPARK" />
            <span class="live-pill">
              <span class="live-dot" />
              SMART PARK OS
            </span>
          </div>

          <h2 class="hero-headline">
            数智云仓<br />
            <span class="hero-gradient">前沿智慧园区中枢</span>
          </h2>
          <p class="hero-lead">
            融合空间数字孪生、实时物联感知与全链路资产运营，让园区每一寸空间可感知、可调度、可增长。
          </p>

          <div class="cap-list">
            <div class="cap-card">
              <span class="cap-num">01</span>
              <div class="cap-copy">
                <strong>空间数字孪生</strong>
                <span>全域建筑、仓配租控与室外绿化一张图可视化</span>
              </div>
            </div>
            <div class="cap-card">
              <span class="cap-num">02</span>
              <div class="cap-copy">
                <strong>智联物业运维</strong>
                <span>24h 实时水印巡检、报修工单与苗木养护全闭环</span>
              </div>
            </div>
            <div class="cap-card">
              <span class="cap-num">03</span>
              <div class="cap-copy">
                <strong>经营资产大脑</strong>
                <span>招商线索、电子合同、能耗缴费与财务实时协同</span>
              </div>
            </div>
          </div>
        </section>

        <!-- 右侧：光学玻璃登录面板 -->
        <div class="login-panel">
          <div class="brand">
            <div class="brand-mark"><el-icon :size="24"><OfficeBuilding /></el-icon></div>
            <div class="brand-text">
              <h1>智慧园区管理系统</h1>
              <p>DIPARK INTELLIGENT CONSOLE</p>
            </div>
          </div>

          <el-form :model="form" ref="formRef" :rules="rules" size="large" @keyup.enter="submit">
            <el-form-item prop="username">
              <el-input v-model="form.username" placeholder="账号" :prefix-icon="User" />
            </el-form-item>
            <el-form-item prop="password">
              <el-input v-model="form.password" type="password" placeholder="密码" show-password :prefix-icon="Lock" />
            </el-form-item>
            <el-button type="primary" class="login-btn" :loading="loading" @click="submit">登 录</el-button>
          </el-form>

          <div class="panel-foot">
            <span class="sec-dot" />
            <span>企业级加密通信 · 实时权限校验</span>
          </div>
        </div>
      </div>
    </div>
    <IcpFooter class="login-icp" />
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { User, Lock } from '@element-plus/icons-vue'
import request from '@/utils/request'
import GrainientBg from '@/components/GrainientBg.vue'
import IcpFooter from '@/components/IcpFooter.vue'
import { useAccessStore } from '@/stores/access'
import { firstNavigationPath } from '@/utils/navigationAccess'

const router = useRouter()
const access = useAccessStore()
const formRef = ref()
const loading = ref(false)
const form = reactive({ username: '', password: '' })
const rules = {
  username: [{ required: true, message: '请输入账号', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

async function submit() {
  await formRef.value.validate()
  loading.value = true
  try {
    const data = await request.post('/auth/login', form)
    access.reset()
    localStorage.setItem('zhyq_token', data.token)
    localStorage.setItem('zhyq_user', data.nickname || data.username)
    // 审批待办按 wf_task.assignee(用户名)过滤,需要原始登录名而非昵称
    localStorage.setItem('zhyq_username', data.username || '')
    await access.load()
    await router.replace(firstNavigationPath(access.paths, access.admin))
    ElMessage.success('欢迎回来,' + (data.nickname || data.username))
  } catch (_) {
    // request.js reports API failures. Do not leave a half-complete login behind.
    localStorage.removeItem('zhyq_token')
    localStorage.removeItem('zhyq_user')
    localStorage.removeItem('zhyq_username')
    access.reset()
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  position: relative;
  overflow: hidden;
  min-height: 100vh;
  min-height: 100dvh;
  padding: 24px 20px 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  background: linear-gradient(145deg, #030917 0%, #071936 52%, #0a2a54 100%);
}
.login-aurora {
  position: absolute;
  inset: 0;
  z-index: 0;
  opacity: .72;
  pointer-events: none;
}
.login-grid {
  position: absolute;
  inset: 0;
  z-index: 1;
  pointer-events: none;
  background-image:
    linear-gradient(rgba(125, 211, 252, .06) 1px, transparent 1px),
    linear-gradient(90deg, rgba(125, 211, 252, .06) 1px, transparent 1px);
  background-size: 44px 44px;
  mask-image: radial-gradient(ellipse 75% 75% at 50% 45%, #000 35%, transparent 100%);
}
.login-orb {
  position: absolute;
  border-radius: 50%;
  filter: blur(80px);
  pointer-events: none;
  z-index: 1;
}
.orb-a {
  width: 440px; height: 440px;
  left: -100px; top: -120px;
  background: rgba(6, 182, 212, .22);
}
.orb-b {
  width: 480px; height: 480px;
  right: -120px; bottom: -140px;
  background: rgba(37, 99, 235, .26);
}

.login-stage {
  position: relative;
  z-index: 2;
  flex: 1;
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px 0;
}
.login-shell {
  width: min(980px, 100%);
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(360px, 410px);
  gap: 48px;
  align-items: center;
}

/* 左侧空间展示 */
.hero-pane {
  color: #f0f7ff;
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.hero-top {
  display: flex;
  align-items: center;
  gap: 14px;
}
.hero-logo {
  height: 24px;
  width: auto;
  object-fit: contain;
}
.live-pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 4px 11px;
  border-radius: 999px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: .12em;
  color: #7dd3fc;
  background: rgba(14, 165, 233, .14);
  border: 1px solid rgba(125, 211, 252, .30);
}
.live-dot {
  width: 7px; height: 7px; border-radius: 50%;
  background: #22d3ee;
  box-shadow: 0 0 0 4px rgba(34, 211, 238, .22), 0 0 12px #22d3ee;
  animation: pulse-dot 2.2s ease-in-out infinite;
}
@keyframes pulse-dot {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: .6; transform: scale(1.25); }
}
.hero-headline {
  margin: 0;
  font-size: clamp(30px, 3.2vw, 42px);
  font-weight: 780;
  line-height: 1.2;
  letter-spacing: -.03em;
  color: #ffffff;
}
.hero-gradient {
  background: linear-gradient(95deg, #67e8f9 0%, #38bdf8 48%, #93c5fd 100%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
.hero-lead {
  margin: 0;
  font-size: 14.5px;
  line-height: 1.7;
  color: rgba(214, 232, 255, .82);
  max-width: 480px;
}
.cap-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 6px;
}
.cap-card {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 13px 16px;
  border-radius: 14px;
  background: rgba(6, 18, 42, .48);
  border: 1px solid rgba(125, 211, 252, .16);
  backdrop-filter: blur(12px);
  transition: border-color .18s ease, transform .18s ease, background .18s ease;
}
.cap-card:hover {
  border-color: rgba(56, 189, 248, .42);
  background: rgba(8, 26, 58, .62);
  transform: translateX(4px);
}
.cap-num {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  font-weight: 700;
  color: #38bdf8;
  width: 30px; height: 30px;
  border-radius: 9px;
  display: grid;
  place-items: center;
  background: rgba(56, 189, 248, .14);
  border: 1px solid rgba(56, 189, 248, .28);
  flex-shrink: 0;
}
.cap-copy { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.cap-copy strong { font-size: 14px; font-weight: 650; color: #f8fbff; }
.cap-copy span { font-size: 12px; color: rgba(196, 218, 245, .78); }

/* 右侧光学玻璃登录卡 */
.login-panel {
  width: 100%;
  background: rgba(255, 255, 255, .94);
  backdrop-filter: blur(24px) saturate(1.4);
  -webkit-backdrop-filter: blur(24px) saturate(1.4);
  border-radius: 22px;
  border: 1px solid rgba(255, 255, 255, .75);
  padding: 40px 36px 28px;
  box-shadow:
    0 28px 70px rgba(2, 8, 24, .52),
    inset 0 1px 0 rgba(255, 255, 255, 1),
    0 0 0 1px rgba(125, 211, 252, .22);
}
.brand { display: flex; align-items: center; gap: 14px; margin-bottom: 30px; }
.brand-mark {
  width: 48px; height: 48px; border-radius: 14px; flex-shrink: 0;
  background: linear-gradient(135deg, #2563eb 0%, #06b6d4 100%);
  display: flex; align-items: center; justify-content: center; color: #fff;
  box-shadow: 0 10px 24px rgba(2, 132, 199, .38);
}
.brand-text h1 { margin: 0; font-size: 20px; font-weight: 720; color: #071326; letter-spacing: .5px; }
.brand-text p {
  margin: 3px 0 0;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 10.5px;
  font-weight: 600;
  color: #0284c7;
  letter-spacing: 1.8px;
}
.login-btn {
  width: 100%;
  height: 46px;
  font-size: 15px;
  font-weight: 650;
  letter-spacing: 6px;
  margin-top: 6px;
  border-radius: 11px !important;
  background: linear-gradient(135deg, #2563eb 0%, #0284c7 100%) !important;
  border: none !important;
  box-shadow: 0 10px 24px rgba(2, 132, 199, .32) !important;
}
.login-btn:hover {
  transform: translateY(-1px);
  box-shadow: 0 14px 30px rgba(2, 132, 199, .42) !important;
}
.panel-foot {
  margin-top: 20px;
  padding-top: 14px;
  border-top: 1px solid rgba(15, 23, 42, .07);
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  font-size: 11.5px;
  color: #64748b;
}
.sec-dot {
  width: 6px; height: 6px; border-radius: 50%;
  background: #10b981;
  box-shadow: 0 0 0 3px rgba(16, 185, 129, .16);
}
.login-icp { position: relative; z-index: 2; }

@media (max-width: 900px) {
  .login-shell {
    grid-template-columns: 1fr;
    max-width: 420px;
    gap: 20px;
  }
  .hero-pane { display: none; }
}
@media (max-width: 767px), (max-width: 1023px) and (max-height: 500px) {
  .login-page { padding: max(20px, env(safe-area-inset-top)) 18px 0; }
  .login-panel { padding: 30px 24px 24px; }
  .brand { gap: 10px; }
  .brand-text h1 { font-size: 18px; letter-spacing: 0; }
  .brand-text p { letter-spacing: .8px; }
}
@media (max-height: 480px) { .login-stage { align-items: flex-start; } }
</style>
