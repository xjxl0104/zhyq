<template>
  <div class="app-wrapper" :class="{ 'is-mobile': isMobile }">
    <header v-if="isMobile" class="mobile-header">
      <button class="mobile-menu-toggle" type="button" aria-label="打开菜单"
              aria-controls="mobile-navigation" :aria-expanded="mobileMenuOpen" @click="mobileMenuOpen = true">
        <el-icon><Menu /></el-icon>
      </button>
      <div class="mobile-heading">
        <span class="mobile-heading__brand">DIPARK · 智慧园区</span>
        <strong :title="currentTitle">{{ currentTitle || '智慧园区' }}</strong>
      </div>
      <ProjectSwitcher class="mobile-project" @switched="onProjectSwitched" />
    </header>
    <el-drawer v-model="mobileMenuOpen" title="全部功能" direction="ltr" size="min(300px, 84vw)"
               class="mobile-navigation" append-to-body :destroy-on-close="true">
      <template #header>
        <div class="mobile-drawer-head">
          <img class="mobile-drawer-logo" src="@/assets/brand/dipark.svg" alt="DIPARK" />
          <div class="mobile-drawer-title">
            <strong>智慧园区管理系统</strong>
            <span>全部功能导航</span>
          </div>
        </div>
      </template>
      <nav id="mobile-navigation" aria-label="主导航">
        <el-menu :default-active="activePath" router unique-opened class="mobile-drawer-menu">
          <MenuItem v-for="(item, i) in menuTree" :key="item.title" :item="item" :top-index="item.topIndex ?? i" @leaf="onClick" />
        </el-menu>
      </nav>
      <template #footer>
        <div class="mobile-account">
          <div class="mobile-account__identity">
            <el-avatar :size="30" class="mobile-account__avatar">{{ uname.charAt(0) }}</el-avatar>
            <div class="mobile-account__meta">
              <span :title="uname">{{ uname }}</span>
              <code class="build-version" :title="buildVersionTitle" :aria-label="buildVersionTitle">{{ buildVersion }}</code>
            </div>
          </div>
          <el-button size="small" type="danger" plain @click="onUserCmd('logout')">退出登录</el-button>
        </div>
      </template>
    </el-drawer>
    <el-container class="body-row" :style="{ '--aside-w': asideWidth }">
      <GrainientBg v-if="!isMobile" class="chrome-aurora" />
      <!-- 侧边栏可收起:财务几张宽表(所有账单、应收明细登记表 28 列)在 232px 侧边栏下
           右侧列会被挤出可视区,收起后表格独占整宽。
           用 v-show 整块摘出布局流,而不是把宽度动画到 0 —— el-aside 是 flex 项,
           改 --el-aside-width 会被内容的 min-content 宽度顶住,收放两头都不干净 -->
      <!-- 收起 = 64px 图标栏,不是整块消失:宽表要横向空间时收窄,但品牌条与图标导航还在,
           视觉上不塌。折叠态 el-menu 走官方 collapse,子菜单变悬浮弹层 -->
      <!-- 宽度从 .body-row 的 --aside-w 取:内容纸的玻璃层(.body-row::after)也靠它定位,收起时一起走 -->
      <el-aside v-if="!isMobile" width="var(--aside-w)" class="sidebar" :class="{ collapsed }">
        <div class="brand-zone">
          <img class="brand-logo" src="@/assets/brand/dipark.svg" alt="DIPARK" />
          <StrokeBrand v-show="!collapsed" />
          <button class="rail-toggle" type="button"
                  :title="collapsed ? '展开菜单' : '收起菜单（表格可用更宽）'"
                  :aria-label="collapsed ? '展开菜单' : '收起菜单'"
                  :aria-expanded="!collapsed" @click="toggleSidebar">
            <el-icon><component :is="collapsed ? 'Expand' : 'Fold'" /></el-icon>
          </button>
        </div>
        <div v-show="!collapsed" class="switcher-zone">
          <ProjectSwitcher @switched="onProjectSwitched" />
        </div>
        <el-scrollbar class="menu-scroll">
          <el-menu :default-active="activePath" router unique-opened class="side-menu"
                   :collapse="collapsed" :collapse-transition="false">
            <MenuItem
              v-for="(item, i) in menuTree"
              :key="item.title"
              :item="item"
              :top-index="item.topIndex ?? i"
              @leaf="onClick"
            />
          </el-menu>
        </el-scrollbar>
        <div class="user-zone">
          <el-dropdown @command="onUserCmd" trigger="click">
            <div class="user">
              <el-avatar :size="32" class="user-avatar">{{ uname.charAt(0) }}</el-avatar>
              <span v-show="!collapsed" class="uname" :title="uname">{{ uname }}</span>
              <code v-show="!collapsed" class="build-version" :title="buildVersionTitle" :aria-label="buildVersionTitle">{{ buildVersion }}</code>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="logout">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
        <IcpFooter compact :stacked="collapsed" class="side-icp" />
      </el-aside>
      <el-main ref="mainRef" id="main-content" tabindex="-1">
        <span class="sr-only" aria-live="polite">{{ currentTitle }}</span>
        <SectionTabs v-if="ready && navGroup && navGroup.tabs.length > 1" :tabs="navGroup.tabs" :label="navGroup.title" />
        <router-view v-if="ready" v-slot="{ Component }">
          <transition name="fade-slide" mode="out-in">
            <keep-alive v-if="alive" :exclude="['TwinDashboard']"><component :is="Component" :key="route.fullPath" /></keep-alive>
          </transition>
        </router-view>
        <div v-else class="layout-loading" v-loading="true" style="height: 60vh"></div>
        <IcpFooter v-if="isMobile" compact class="mobile-icp" />
        <FeedbackFab />
      </el-main>
    </el-container>
    <nav v-if="isMobile" class="mobile-tabbar" aria-label="移动端快捷导航">
      <button
        v-for="tab in mobileQuickTabs"
        :key="tab.path"
        type="button"
        class="mobile-tabbar__item"
        :class="{ active: isQuickTabActive(tab.path) }"
        @click="router.push(tab.path)"
      >
        <el-icon><component :is="tab.icon" /></el-icon>
        <span>{{ tab.label }}</span>
      </button>
      <button
        type="button"
        class="mobile-tabbar__item"
        :class="{ active: mobileMenuOpen }"
        @click="mobileMenuOpen = true"
      >
        <el-icon><Grid /></el-icon>
        <span>全部菜单</span>
      </button>
    </nav>
  </div>
</template>

<script setup>
import { computed, ref, watch, onMounted, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import request from '@/utils/request'
import { useProjectStore } from '@/stores/project'
import { useAccessStore } from '@/stores/access'
import { navigationGroup } from '@/utils/navigationAccess'
import SectionTabs from './SectionTabs.vue'
import GrainientBg from '@/components/GrainientBg.vue'
import StrokeBrand from './StrokeBrand.vue'
import MenuItem from './MenuItem.vue'
import ProjectSwitcher from './ProjectSwitcher.vue'
import FeedbackFab from '@/views/suggestion/FeedbackFab.vue'
import IcpFooter from '@/components/IcpFooter.vue'
import { useResponsive } from '@/composables/useResponsive'
import { Menu, Grid, House, Wallet, List, UserFilled, Document } from '@element-plus/icons-vue'

const route = useRoute()
const router = useRouter()
const projectStore = useProjectStore()
const accessStore = useAccessStore()
const menuTree = computed(() => accessStore.navigation)
const { isMobile } = useResponsive()
const mobileMenuOpen = ref(false)
const configuredCommit = String(import.meta.env.VITE_GIT_SHA || '').trim().toLowerCase()
const buildCommit = /^[0-9a-f]{40}$/.test(configuredCommit) ? configuredCommit : ''
const buildVersion = buildCommit ? buildCommit.slice(0, 7) : '未标记'
const buildVersionTitle = buildCommit ? `构建提交 ${buildCommit}` : '构建时未提供有效的提交号'
watch(() => route.fullPath, () => {
  mobileMenuOpen.value = false
  nextTick(() => { if (mainRef.value?.$el) mainRef.value.$el.scrollTop = 0 })
})
watch(isMobile, () => { mobileMenuOpen.value = false })

// 收起状态存 localStorage:切页面/刷新后保持,不然每次进宽表页都要重按一次
const COLLAPSE_KEY = 'zhyq_sidebar_collapsed'
const collapsed = ref(localStorage.getItem(COLLAPSE_KEY) === '1')
// 侧栏两档宽度只在这里定义,经 .body-row 的 --aside-w 同时喂给 el-aside 和内容纸的玻璃层
const SIDEBAR_WIDTH = { open: '232px', rail: '64px' }
const asideWidth = computed(() => isMobile.value ? '0px' : (collapsed.value ? SIDEBAR_WIDTH.rail : SIDEBAR_WIDTH.open))

const mainRef = ref(null)
function toggleSidebar() {
  collapsed.value = !collapsed.value
  localStorage.setItem(COLLAPSE_KEY, collapsed.value ? '1' : '0')
  // el-table 的固定列/横向滚动条按挂载时的宽度算,容器变宽后要让它重算
  nextTick(() => window.dispatchEvent(new Event('resize')))
}

const ready = ref(false) // init 门闸
const alive = ref(true)  // keep-alive 拨断开关

onMounted(async () => {
  try {
    await projectStore.init()
  } catch (e) {
    // 项目列表拉取失败不应卡死整个后台;放行渲染,切换器显示"暂无项目"
    console.error('项目初始化失败', e)
  } finally {
    ready.value = true
  }
})

// 切换项目：拨断 keep-alive，重挂当前页并刷新项目上下文数据。
async function onProjectSwitched() {
  alive.value = false
  await nextTick()
  alive.value = true
}
const navGroup = computed(() => navigationGroup(route.path, accessStore.navigation))
// 合并入口下的页面,侧边栏高亮落在该入口上。
const activePath = computed(() => navGroup.value?.path || route.path)
const currentTitle = computed(() => route.meta.title || '')
const uname = ref(localStorage.getItem('zhyq_user') || '管理员')

const MOBILE_PREFERRED_TABS = [
  { path: '/dashboard', label: '工作台', icon: House },
  { path: '/energy/fee-summary', label: '缴费', icon: Wallet },
  { path: '/oa/task', label: '任务', icon: List },
  { path: '/oa/staff', label: '员工', icon: UserFilled },
  { path: '/oa/document', label: '公文', icon: Document }
]

function collectLeafPaths(nodes, out = []) {
  for (const n of nodes || []) {
    if (n?.path && !n.children?.length) {
      out.push({ path: n.path, title: n.title || '' })
    }
    if (n?.children?.length) collectLeafPaths(n.children, out)
  }
  return out
}

const mobileQuickTabs = computed(() => {
  const leaves = collectLeafPaths(menuTree.value)
  const leafSet = new Set(leaves.map((l) => l.path))
  const picked = []
  for (const item of MOBILE_PREFERRED_TABS) {
    if (leafSet.has(item.path) && picked.length < 4) {
      picked.push(item)
    }
  }
  if (picked.length < 4) {
    for (const leaf of leaves) {
      if (picked.length >= 4) break
      if (picked.some((p) => p.path === leaf.path)) continue
      picked.push({ path: leaf.path, label: (leaf.title || '页面').slice(0, 4), icon: Document })
    }
  }
  return picked
})

function isQuickTabActive(path) {
  return activePath.value === path || route.path === path
}


async function onUserCmd(cmd) {
  if (cmd === 'logout') {
    try { await request.post('/auth/logout') } catch (e) { /* token 已失效也照常退 */ }
    localStorage.removeItem('zhyq_token')
    localStorage.removeItem('zhyq_user')
    localStorage.removeItem('zhyq_username')
    projectStore.reset()
    accessStore.reset()
    router.push('/login')
  }
}

function onClick(c) {
  mobileMenuOpen.value = false
  if (c.target === '_blank') {
    window.open(router.resolve(c.path).href, '_blank')
  }
}
</script>

<style scoped>
/* 底层氛围光:给透明玻璃侧栏/顶栏提供可透衬的内容 */
.app-wrapper {
  position: relative;
  height: 100vh;
  overflow: hidden;
  background: var(--bg-body);
}
/* chrome:深空曜石蓝 × 量子极光铺满整个画框,光学玻璃内容纸悬浮嵌入 */
.body-row {
  position: relative;
  height: 100%;
  background: linear-gradient(155deg, #030917 0%, #071733 45%, #0c2b59 100%);
  /* 画框几何:内容纸留缝 / 圆角,纸与玻璃层共用同一组数;侧栏宽 --aside-w 由模板按收起状态写在本元素上 */
  --paper-gap: 12px;
  --paper-radius: 22px;
  /* 光学毛玻璃配方:高通透冰瓷白,选中舌头与内容纸同一材质,拼接无缝 */
  --glass-bg: rgba(247, 250, 255, .91);
  --glass-filter: blur(26px) saturate(1.45);
}
/* 智慧园区建筑坐标微网格:铺在极光之上、侧栏与玻璃纸之下,克制呈现前沿空间科技感 */
.body-row::before {
  content: '';
  position: absolute;
  inset: 0;
  z-index: 0;
  pointer-events: none;
  background-image:
    linear-gradient(rgba(125, 211, 252, .048) 1px, transparent 1px),
    linear-gradient(90deg, rgba(125, 211, 252, .048) 1px, transparent 1px);
  background-size: 36px 36px;
  mask-image: radial-gradient(ellipse 80% 80% at 12% 35%, rgba(0, 0, 0, .9), transparent 85%);
}
/* 内容纸的光学玻璃层:独立于 .el-main 铺在其正下方,附带高光镜面边缘与建筑级悬浮投影 */
.body-row::after {
  content: '';
  position: absolute;
  top: var(--paper-gap);
  right: var(--paper-gap);
  bottom: var(--paper-gap);
  left: var(--aside-w, 232px);
  z-index: 0;
  transition: left .2s ease;   /* 与 .sidebar 的 width 过渡同步,收起/展开时玻璃跟着侧栏走 */
  border-radius: var(--paper-radius);
  background: var(--glass-bg);
  -webkit-backdrop-filter: var(--glass-filter);
  backdrop-filter: var(--glass-filter);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, .95),
    0 0 0 1px rgba(125, 211, 252, .22),
    0 24px 64px rgba(2, 6, 23, .45);
  pointer-events: none;
}
@supports not ((backdrop-filter: blur(1px)) or (-webkit-backdrop-filter: blur(1px))) {
  .body-row { --glass-bg: rgba(248, 251, 255, .97); }
}
@media (prefers-reduced-transparency: reduce) {
  .body-row { --glass-bg: rgba(248, 251, 255, .98); }
}
/* 极光只铺 chrome:垫在最底层,白色内容纸不透明,自然只透出侧栏与外框区域 */
.chrome-aurora {
  position: absolute;
  inset: 0;
  z-index: 0;
  pointer-events: none;
  opacity: .82;
}
/* 深空暗色纱罩:钳制装饰层有效亮度,保证侧栏文字高对比度与沉静质感 */
.chrome-aurora::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(180deg, rgba(3, 9, 23, .48), rgba(4, 15, 36, .24) 48%, rgba(3, 9, 23, .56));
}

/* —— 侧栏:唯一 chrome,自上而下 品牌/项目切换/菜单/用户 —— */
.sidebar {
  position: relative;
  overflow: hidden;
  transition: width .2s ease;
  z-index: 1;
  --line-text: #a9c2df;
  --menu-hover: #f8fbff;   /* 悬停纯白高光 */
  --menu-active: #38bdf8;  /* 量子青高光 */
  background: transparent;
  display: flex;
  flex-direction: column;
  padding: 16px 0 10px;
}
/* 收起按钮放在品牌条右侧,跟着侧边栏走,不再是贴边浮动的一小片 */
.rail-toggle {
  margin-left: auto;
  flex-shrink: 0;
  width: 26px;
  height: 26px;
  padding: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: var(--line-text);
  cursor: pointer;
  transition: background .18s ease, color .18s ease;
}
.rail-toggle:hover { background: rgba(255, 255, 255, .12); color: var(--menu-hover); }
.rail-toggle:focus-visible { outline: 2px solid var(--menu-active); outline-offset: 1px; }
/* 折叠态:品牌条只剩按钮,居中摆放 */
.sidebar.collapsed .brand-zone { justify-content: center; padding: 6px 0 12px; }
.sidebar.collapsed .brand-logo { display: none; }
.sidebar.collapsed .rail-toggle { margin-left: 0; }
/* el-menu collapse 下隐掉自定义的序号与文字,只留图标 */
.sidebar.collapsed .side-menu :deep(.menu-index),
.sidebar.collapsed .side-menu :deep(.menu-label) { display: none; }
.sidebar.collapsed .user-zone { align-items: center; }
.sidebar.collapsed .user { justify-content: center; padding-inline: 0; }

.brand-zone {
  padding: 6px 14px 12px;
  display: flex;
  align-items: center;
  gap: 6px;
}
.brand-logo { height: 18px; width: auto; max-width: 94px; object-fit: contain; flex-shrink: 0; }
.brand-zone :deep(.stroke-brand) { flex: 1; min-width: 0; }
.switcher-zone { padding: 0 14px 12px; }
.switcher-zone :deep(.project-switcher) { width: 100%; }
.user-zone {
  display: flex;
  flex-direction: column;
  padding: 10px 12px 4px;
  border-top: 1px solid rgba(148, 210, 255, .14);
}
.user {
  display: flex; align-items: center; gap: 10px;
  width: 100%; min-width: 0; box-sizing: border-box;
  cursor: pointer;
  padding: 8px 10px;
  border-radius: 11px;
  background: rgba(255, 255, 255, .035);
  border: 1px solid rgba(148, 210, 255, .09);
  transition: background .18s ease, border-color .18s ease;
}
.user:hover { background: rgba(56, 189, 248, .10); border-color: rgba(56, 189, 248, .28); }
.user-avatar {
  background: linear-gradient(135deg, #06b6d4 0%, #2563eb 100%);
  box-shadow: 0 0 12px rgba(6, 182, 212, .35);
  font-size: 14px; font-weight: 600;
  flex-shrink: 0;
}
.user-zone :deep(.el-dropdown) { width: 100%; min-width: 0; }
.uname { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13.5px; font-weight: 550; color: #e6f2ff; }
.build-version {
  display: block;
  flex-shrink: 0;
  color: #7dd3fc;
  background: rgba(56, 189, 248, .12);
  border: 1px solid rgba(56, 189, 248, .22);
  padding: 1px 6px;
  border-radius: 999px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 10px;
  line-height: 1.5;
  white-space: nowrap;
}
.menu-scroll { flex: 1; position: relative; z-index: 1; }
/* ICP 备案号:侧栏最底部,不占内容纸的高度(首页驾驶舱等按视口高度排版,不能动纸的几何) */
.side-icp { --icp-pad: 2px 10px 12px; flex-shrink: 0; position: relative; z-index: 1; }
.sidebar.collapsed .side-icp { --icp-pad: 2px 2px 10px; }
.menu-scroll :deep(.el-scrollbar__view) { min-height: 100%; }
.menu-scroll :deep(.el-scrollbar__thumb) { background: rgba(255, 255, 255, .22); }

.side-menu {
  border-right: none;
  width: 100%;
  padding: 12px 8px;
  --el-menu-item-height: 42px;
  --el-menu-sub-item-height: 38px;
  --el-menu-bg-color: transparent;
  --el-menu-text-color: var(--line-text);
  --el-menu-hover-bg-color: transparent;
  --el-menu-hover-text-color: var(--menu-hover);
  --el-menu-active-color: var(--menu-active);
}
.menu-scroll :deep(.side-menu > .el-sub-menu) { margin-bottom: 8px; }

/* 菜单项:纯文字行,reactbits 式颜色 hover(蓝紫)/选中(深紫) */
.side-menu :deep(.el-menu-item),
.side-menu :deep(.el-sub-menu__title) {
  height: 42px;
  border-radius: 8px;
  margin-bottom: 2px;
  background: transparent;
  font-weight: 500;
  color: var(--line-text);
  transition: color .18s ease, transform .2s ease;
}
/* hover:向右小抖动后停在 3px,离开平滑归位;白舌头选中项不参与(避免破坏通气圆角) */
.side-menu :deep(.el-menu-item:not(.is-active):hover),
.side-menu :deep(.el-sub-menu__title:hover) {
  transform: translateX(3px);
  animation: menu-jiggle .38s ease;
}
@keyframes menu-jiggle {
  0% { transform: translateX(0); }
  38% { transform: translateX(6px); }
  66% { transform: translateX(1.5px); }
  100% { transform: translateX(3px); }
}
@media (prefers-reduced-motion: reduce) {
  .side-menu :deep(.el-menu-item:not(.is-active):hover),
  .side-menu :deep(.el-sub-menu__title:hover) {
    transform: none;
    animation: none;
  }
}
.side-menu :deep(.menu-index) {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 11px;
  letter-spacing: .08em;
  color: inherit;
  opacity: .72;
  margin-right: 8px;
}
.side-menu :deep(.el-menu-item:hover),
.side-menu :deep(.el-sub-menu__title:hover) {
  background: transparent;
  color: var(--menu-hover);
}
/* 选中态:毛玻璃舌头与右侧内容纸连通(PinHome 式),上下反向圆角"通气"。
   玻璃分三块各自 backdrop-filter:舌身(.tongue-glass span)+ 上下两个圆角 fillet(伪元素)。
   三块必须同为 li 的直接子级、互不嵌套:带 backdrop-filter 的元素会成为其后代的
   backdrop root,fillet 若嵌在舌身里就只能取到空背景、糊不出来 */
.side-menu :deep(.el-menu-item.is-active) {
  position: relative;
  z-index: 0;                      /* 建立层叠上下文:z-index:-1 的舌身垫在文字下、仍留在 li 内 */
  background: transparent;
  color: var(--brand);
  font-weight: 600;
  margin-right: -8px;              /* 探出菜单右内边距,贴上内容纸 */
  border-radius: 12px 0 0 12px;
}
.side-menu :deep(.el-menu-item.is-active .el-icon) { color: var(--brand); }
.side-menu :deep(.tongue-glass) { display: none; }
.side-menu :deep(.el-menu-item.is-active > .tongue-glass) {
  display: block;
  position: absolute;
  inset: 0;
  z-index: -1;
  border-radius: inherit;
  background: var(--glass-bg);
  box-shadow: inset 3px 0 0 #0284c7, inset 0 1px 0 rgba(255, 255, 255, .92);
  -webkit-backdrop-filter: var(--glass-filter);
  backdrop-filter: var(--glass-filter);
  pointer-events: none;
}
.side-menu :deep(.el-menu-item.is-active)::before,
.side-menu :deep(.el-menu-item.is-active)::after {
  content: '';
  position: absolute;
  right: 0;
  width: 14px;
  height: 14px;
  background: var(--glass-bg);
  -webkit-backdrop-filter: var(--glass-filter);
  backdrop-filter: var(--glass-filter);
  pointer-events: none;
}
/* fillet = 14px 方块挖掉一个 1/4 圆(圆心在方块贴舌头的那个角),剩下的月牙就是反向圆角 */
.side-menu :deep(.el-menu-item.is-active)::before {
  top: -14px;
  clip-path: path('M14 0 V14 H0 A14 14 0 0 0 14 0 Z');
}
.side-menu :deep(.el-menu-item.is-active)::after {
  bottom: -14px;
  clip-path: path('M14 14 V0 H0 A14 14 0 0 1 14 14 Z');
}
.side-menu :deep(.el-menu-item:focus-visible),
.side-menu :deep(.el-sub-menu__title:focus-visible) {
  outline: 2px solid rgba(255, 255, 255, .55);
  outline-offset: -2px;
}
/* 嵌套子菜单 ul 的盒子延伸到侧栏右缘。Element Plus 展开/收起动画全程会给这个 ul
   写 overflow:hidden,舌头靠 margin-right:-8px 伸出 ul 的那 8px 会在第一帧被裁掉、
   与内容纸硬生生断开;让 ul 自带 8px 右内边距,舌头就落在它的 padding 盒内,动画全程贴纸 */
.side-menu :deep(.el-sub-menu .el-menu) {
  padding-left: 0;
  padding-right: 8px;
  margin-right: -8px;
}
/* 动画期间把 EP 写在 style 属性上的 overflow:hidden 换成 clip(不建滚动容器、不撑大侧栏滚动区),
   并只在顶部放开 14px:首项舌头的上反圆角落在父级标题行内、ul 盒子之外,否则同样第一帧就消失。
   底部不放开,折叠中的内容会盖到下一组标题上 */
.side-menu :deep(.el-sub-menu .el-menu.el-collapse-transition-leave-active),
.side-menu :deep(.el-sub-menu .el-menu.el-collapse-transition-enter-active) {
  overflow: clip !important;
  overflow-clip-margin: 14px;
  clip-path: inset(-14px 0 0 0);
}
/* 放开的那个角随折叠同步淡出/淡入,否则 ul 折到 0 高时会孤零零剩一个角、展开时又先冒出一个角 */
.side-menu :deep(.el-collapse-transition-leave-active > .el-menu-item.is-active:first-child)::before,
.side-menu :deep(.el-collapse-transition-enter-active > .el-menu-item.is-active:first-child)::before {
  transition: opacity var(--el-transition-duration) ease-in-out;
}
.side-menu :deep(.el-collapse-transition-leave-active > .el-menu-item.is-active:first-child)::before,
.side-menu :deep(.el-collapse-transition-enter-from > .el-menu-item.is-active:first-child)::before {
  opacity: 0;
}
.side-menu :deep(.el-sub-menu .el-menu-item) { min-width: auto; }
.side-menu :deep(.el-icon) { font-size: 17px; }

.sr-only {
  position: absolute;
  width: 1px; height: 1px;
  padding: 0; margin: -1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
  border: 0;
}

/* 项目切换器玻璃化(深空光学质感) */
.switcher-zone :deep(.project-switcher .el-select__wrapper) {
  background: rgba(6, 182, 212, .08);
  border-radius: 10px !important;
  box-shadow: 0 0 0 1px rgba(125, 211, 252, .24) inset !important;
  transition: box-shadow .18s ease, background .18s ease;
}
.switcher-zone :deep(.project-switcher .el-select__wrapper.is-hovering:not(.is-focused)) {
  background: rgba(6, 182, 212, .14);
  box-shadow: 0 0 0 1px rgba(56, 189, 248, .48) inset !important;
}
.switcher-zone :deep(.project-switcher .el-select__selected-item),
.switcher-zone :deep(.project-switcher .el-select__placeholder) { color: #eef7ff; font-weight: 500; }
.switcher-zone :deep(.project-switcher .el-select__caret),
.switcher-zone :deep(.project-switcher .el-select__prefix) { color: #7dd3fc; }
.switcher-zone :deep(.project-empty) { color: #7dd3fc; }
.switcher-zone :deep(.project-empty .el-icon) { font-size: 16px; }

/* 内容"纸":毛玻璃(玻璃本体在 .body-row::after),上下右留缝,四角圆角,被 chrome 包裹;
   纸内卡片保持不透明白,只有页面底色透出氛围光 */
.el-main {
  position: relative;
  z-index: 1;
  background: transparent;
  margin: var(--paper-gap) var(--paper-gap) var(--paper-gap) 0;
  height: calc(100% - var(--paper-gap) * 2);
  border-radius: var(--paper-radius);
  padding: 0;
  overflow-x: hidden;       /* 页面级横向滚动禁用:宽表格由 el-table 自己就近滚动 */
  overflow-y: auto;
  scrollbar-gutter: stable; /* 滚动条出现/消失不再引起内容抖动 */
  isolation: isolate;
  clip-path: inset(0 round var(--paper-radius));
}

/* 路由切换微动效 */
.fade-slide-enter-active, .fade-slide-leave-active { transition: all .2s ease; }
.fade-slide-enter-from { opacity: 0; transform: translateY(8px); }
.fade-slide-leave-to { opacity: 0; transform: translateY(-6px); }
</style>

<style scoped>
.app-wrapper.is-mobile { display: flex; flex-direction: column; height: 100dvh; background: var(--bg-body); }
.mobile-header {
  position: relative; z-index: 20;
  display: flex; align-items: center; gap: 10px; flex-shrink: 0;
  padding: calc(10px + env(safe-area-inset-top)) max(12px, env(safe-area-inset-right)) 10px max(12px, env(safe-area-inset-left));
  color: #fff;
  background: linear-gradient(135deg, #040d21 0%, #0a224d 55%, #0284c7 100%);
  border-bottom: 1px solid rgba(125, 211, 252, .22);
  box-shadow: 0 6px 20px rgba(4, 13, 33, .28);
}
.mobile-menu-toggle {
  display: grid; place-items: center; flex: 0 0 38px; width: 38px; height: 38px; padding: 0;
  color: #fff; border: 1px solid rgba(255, 255, 255, .22); border-radius: 10px;
  background: rgba(255, 255, 255, .12); cursor: pointer;
  transition: background .16s ease, transform .12s ease;
}
.mobile-menu-toggle:active { transform: scale(.94); background: rgba(255, 255, 255, .22); }
.mobile-menu-toggle .el-icon { font-size: 20px; }
.mobile-menu-toggle:focus-visible { outline: 2px solid #fff; outline-offset: 2px; }
.mobile-heading { display: grid; gap: 1px; flex: 1; min-width: 0; }
.mobile-heading__brand { font-size: 10.5px; letter-spacing: .04em; color: rgba(224, 231, 255, .82); line-height: 1.2; }
.mobile-heading strong { font-size: 15.5px; font-weight: 650; line-height: 1.3; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mobile-project { width: 120px; flex: 0 0 120px; }
.mobile-project :deep(.el-select__wrapper) {
  min-height: 36px; border-radius: 10px;
  background: rgba(255, 255, 255, .14);
  box-shadow: 0 0 0 1px rgba(255, 255, 255, .24) inset !important;
}
.mobile-project :deep(.el-select__selected-item),
.mobile-project :deep(.el-select__placeholder) { color: #fff; font-size: 12.5px; }
.mobile-project :deep(.el-select__caret),
.mobile-project :deep(.el-select__prefix) { color: rgba(224, 231, 255, .9); }
.mobile-project :deep(.project-empty) { color: rgba(224, 231, 255, .88); font-size: 12px; }
.is-mobile .body-row { flex: 1; min-height: 0; height: auto; --paper-gap: 0px; --paper-radius: 0px; background: var(--bg-body); }
.is-mobile .body-row::after { display: none; }
.is-mobile .el-main {
  height: 100%; margin: 0; min-width: 0; padding-bottom: 0;
  border-radius: 0; clip-path: none; isolation: auto; scrollbar-gutter: auto;
  overflow-x: hidden; overflow-y: auto; -webkit-overflow-scrolling: touch;
}
.mobile-icp {
  --icp-text: var(--el-text-color-secondary); --icp-link: var(--el-text-color-secondary); --icp-link-hover: var(--el-color-primary);
  --icp-pad: 10px 12px 16px;
  background: transparent; border-top: none;
}
.mobile-tabbar {
  position: relative;
  z-index: 25;
  flex: 0 0 auto;
  display: grid;
  grid-auto-flow: column;
  grid-auto-columns: minmax(0, 1fr);
  align-items: stretch;
  padding: 5px max(6px, env(safe-area-inset-right)) calc(5px + env(safe-area-inset-bottom)) max(6px, env(safe-area-inset-left));
  background: rgba(255, 255, 255, .96);
  -webkit-backdrop-filter: blur(14px);
  backdrop-filter: blur(14px);
  border-top: 1px solid #e2e8f0;
  box-shadow: 0 -4px 14px rgba(15, 23, 42, .06);
}
.mobile-tabbar__item {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  min-height: 46px;
  padding: 4px 2px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: #64748b;
  font-size: 11px;
  font-weight: 500;
  line-height: 1.2;
  cursor: pointer;
  transition: color .15s ease, background .15s ease, transform .1s ease;
}
.mobile-tabbar__item .el-icon { font-size: 19px; }
.mobile-tabbar__item:active { transform: scale(.94); background: #f1f5f9; }
.mobile-tabbar__item.active {
  color: #0284c7;
  font-weight: 650;
  background: linear-gradient(180deg, rgba(14, 165, 233, .12), rgba(37, 99, 235, .08));
}
.mobile-drawer-head { display: flex; align-items: center; gap: 10px; min-width: 0; }
.mobile-drawer-logo { height: 20px; width: auto; filter: brightness(0) saturate(100%) invert(32%) sepia(93%) saturate(1900%) hue-rotate(196deg) brightness(92%) contrast(98%); flex-shrink: 0; }
.mobile-drawer-title { display: flex; flex-direction: column; min-width: 0; }
.mobile-drawer-title strong { font-size: 14.5px; font-weight: 700; color: var(--text-title); line-height: 1.25; }
.mobile-drawer-title span { font-size: 11px; color: var(--text-secondary); }
.mobile-account { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.mobile-account__identity { min-width: 0; display: flex; align-items: center; gap: 9px; text-align: left; }
.mobile-account__avatar { background: linear-gradient(135deg, #06b6d4, #2563eb); color: #fff; font-size: 13px; font-weight: 600; flex-shrink: 0; }
.mobile-account__meta { min-width: 0; display: flex; flex-direction: column; gap: 1px; }
.mobile-account__meta > span { font-size: 13.5px; font-weight: 600; color: var(--text-title); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mobile-account > .el-button { flex-shrink: 0; }
.mobile-account .build-version { color: var(--el-text-color-secondary); font-size: 10.5px; }
.mobile-drawer-menu { border: 0; --el-menu-item-height: 44px; --el-menu-sub-item-height: 42px; padding: 6px 4px; }
.mobile-drawer-menu :deep(.el-menu-item), .mobile-drawer-menu :deep(.el-sub-menu__title) { min-height: 44px; border-radius: 10px; margin-bottom: 2px; font-size: 14px; }
.mobile-drawer-menu :deep(.el-menu-item.is-active) { background: var(--el-color-primary-light-9); color: var(--brand); font-weight: 600; }
.mobile-drawer-menu :deep(.tongue-glass), .mobile-drawer-menu :deep(.menu-index) { display: none; }
</style>
