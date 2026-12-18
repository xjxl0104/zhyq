<template>
  <div class="manual-wrap" v-loading="loading">
    <!-- 顶部操作栏 -->
    <div class="manual-bar">
      <div class="mb-left">
        <strong>四季绿化养护手册</strong>
        <el-tag v-if="editing" type="warning" size="small" effect="dark">编辑中</el-tag>
        <span v-else-if="updateTime" class="mb-meta">最近更新：{{ updateTime }}</span>
      </div>
      <div class="mb-right">
        <template v-if="!editing">
          <el-button size="small" type="primary" @click="startEdit">编辑手册</el-button>
        </template>
        <template v-else>
          <el-popconfirm title="确认恢复为默认养护手册内容？（需点保存生效）" @confirm="resetToDefault">
            <template #reference>
              <el-button size="small">恢复默认</el-button>
            </template>
          </el-popconfirm>
          <el-button size="small" @click="cancelEdit">取消</el-button>
          <el-button size="small" type="primary" :loading="saving" @click="saveManual">保存手册</el-button>
        </template>
      </div>
    </div>

    <!-- 四季养护要点日历（自动高亮当前季节） -->
    <div class="season-grid">
      <div
        v-for="(s, sIdx) in activeData.seasons"
        :key="s.key || sIdx"
        class="season-card"
        :class="[s.key, { current: s.key === currentSeason }]"
      >
        <div class="sc-head">
          <div class="sc-title">
            <span class="sc-emoji">{{ s.emoji }}</span>
            <template v-if="!editing">
              <strong>{{ s.name }}</strong>
              <span class="sc-months">{{ s.months }}</span>
            </template>
            <template v-else>
              <el-input v-model="s.name" size="small" style="width: 100px" placeholder="季节名称" />
              <el-input v-model="s.months" size="small" style="width: 96px" placeholder="月份" />
            </template>
          </div>
          <el-tag v-if="s.key === currentSeason" type="success" effect="dark" size="small">当前季节</el-tag>
        </div>

        <div v-if="!editing" class="sc-focus">{{ s.focus }}</div>
        <el-input v-else v-model="s.focus" size="small" placeholder="本季养护核心主题" />

        <ul v-if="!editing" class="sc-list">
          <li v-for="(pt, idx) in s.points" :key="idx">{{ pt }}</li>
        </ul>
        <div v-else class="edit-list">
          <div v-for="(_, idx) in s.points" :key="idx" class="edit-row">
            <el-input v-model="s.points[idx]" type="textarea" :autosize="{ minRows: 1, maxRows: 3 }" size="small" />
            <el-button link type="danger" size="small" @click="s.points.splice(idx, 1)">删</el-button>
          </div>
          <el-button size="small" plain type="success" @click="s.points.push('')">+ 添加要点</el-button>
        </div>
      </div>
    </div>

    <!-- 通用四大养护原则 -->
    <div class="section-card">
      <div class="sec-head">
        <h4>通用养护标准（一线作业准则）</h4>
        <el-button v-if="editing" size="small" type="primary" plain @click="addPrinciple">+ 新增分类</el-button>
      </div>
      <div class="rules-grid">
        <div v-for="(r, rIdx) in activeData.principles" :key="rIdx" class="rule-box">
          <div class="rb-head">
            <template v-if="!editing">
              <div class="rb-title">{{ r.icon }} {{ r.title }}</div>
            </template>
            <template v-else>
              <el-input v-model="r.title" size="small" placeholder="准则标题" />
              <el-button link type="danger" size="small" @click="activeData.principles.splice(rIdx, 1)">删</el-button>
            </template>
          </div>
          <ul v-if="!editing">
            <li v-for="(line, i) in r.items" :key="i">{{ line }}</li>
          </ul>
          <div v-else class="edit-list">
            <div v-for="(_, i) in r.items" :key="i" class="edit-row">
              <el-input v-model="r.items[i]" type="textarea" :autosize="{ minRows: 1, maxRows: 3 }" size="small" />
              <el-button link type="danger" size="small" @click="r.items.splice(i, 1)">删</el-button>
            </div>
            <el-button size="small" plain @click="r.items.push('')">+ 添加条目</el-button>
          </div>
        </div>
      </div>
    </div>

    <!-- 常见问题与作业安全 -->
    <div class="bottom-two">
      <div class="section-card">
        <div class="sec-head">
          <h4>现场常见问题速查</h4>
          <el-button v-if="editing" size="small" type="primary" plain @click="activeData.faqs.push({ q: '', a: '' })">+ 新增问答</el-button>
        </div>
        <div class="qa-list">
          <div v-for="(qa, i) in activeData.faqs" :key="i" class="qa-item">
            <template v-if="!editing">
              <div class="qa-q">{{ qa.q }}</div>
              <div class="qa-a">{{ qa.a }}</div>
            </template>
            <template v-else>
              <div class="edit-row">
                <el-input v-model="qa.q" size="small" placeholder="问题标题" />
                <el-button link type="danger" size="small" @click="activeData.faqs.splice(i, 1)">删</el-button>
              </div>
              <el-input v-model="qa.a" type="textarea" :autosize="{ minRows: 2, maxRows: 4 }" size="small" placeholder="处理办法" style="margin-top: 4px" />
            </template>
          </div>
        </div>
      </div>

      <div class="section-card">
        <div class="sec-head">
          <h4>安全作业须知与工具清单</h4>
          <el-button v-if="editing" size="small" type="primary" plain @click="activeData.safeties.push({ q: '', a: '' })">+ 新增条款</el-button>
        </div>
        <div class="qa-list">
          <div v-for="(sf, i) in activeData.safeties" :key="i" class="qa-item">
            <template v-if="!editing">
              <div class="qa-q">{{ sf.q }}</div>
              <div class="qa-a">{{ sf.a }}</div>
            </template>
            <template v-else>
              <div class="edit-row">
                <el-input v-model="sf.q" size="small" placeholder="标题" />
                <el-button link type="danger" size="small" @click="activeData.safeties.splice(i, 1)">删</el-button>
              </div>
              <el-input v-model="sf.a" type="textarea" :autosize="{ minRows: 2, maxRows: 4 }" size="small" placeholder="具体要求" style="margin-top: 4px" />
            </template>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { greeningPlantApi } from '@/api/property'

const DEFAULT_MANUAL = {
  seasons: [
    {
      key: 'spring',
      emoji: '🌱',
      name: '春季养护',
      months: '3 - 5 月',
      focus: '萌芽期促生长 · 整形防虫',
      points: [
        '追施一次萌芽肥（有机肥或复合肥），恢复树势。',
        '紫薇、木绣球、绣球花等开花灌木修剪整形，为花期蓄力。',
        '气温回升后逐步加密浇水频次，保持土壤微润。',
        '马尼拉草坪、玉龙草返青，开展春季首次平整修剪。',
        '蚜虫、介壳虫进入活跃期，重点检查嫩梢与叶背。'
      ]
    },
    {
      key: 'summer',
      emoji: '☀️',
      name: '夏季养护',
      months: '6 - 8 月',
      focus: '抗旱防涝 · 防台防虫',
      points: [
        '浇水避开正午高温（上午 10 点前或下午 4 点后浇透）。',
        '暴雨后及时巡查树盘与花境积水，开沟排水防烂根。',
        '花灌木花后及时修剪残花，促发二次开花。',
        '高温高湿严防红蜘蛛、蚜虫、白粉病，竹芋类注意喷雾降温。',
        '台风大风预警前核查古桩荔枝、造型罗汉松等支撑稳固性。'
      ]
    },
    {
      key: 'autumn',
      emoji: '🍁',
      name: '秋季养护',
      months: '9 - 11 月',
      focus: '蓄养越冬 · 造型控形',
      points: [
        '施一次秋肥（以腐熟有机肥为主）储备越冬养分。',
        '随气温回落逐步减少浇水频次，控制新梢徒长。',
        '造型罗汉松、海桐球、三角梅、紫薇开展秋季整形蓄剪。',
        '红枫、鸡爪槭观赏期加强树盘落叶清理与巡护。',
        '提前准备鹤望兰、竹芋类、发财树等不耐寒品种防寒物资。'
      ]
    },
    {
      key: 'winter',
      emoji: '❄️',
      name: '冬季养护',
      months: '12 - 2 月',
      focus: '休眠冬剪 · 防寒清园',
      points: [
        '落叶花灌木（紫薇、木绣球等）冬剪重剪，剪除病弱交叉枝。',
        '浇水频次降至最低，午间择暖补水，土壤偏干防冻根。',
        '基本停施追肥，可结合冬耕沿树冠外缘施一次有机基肥。',
        '低于 5℃ 时覆盖无纺布或培土，重点保护鹤望兰、发财树、竹芋。',
        '彻底清园清理枯枝落叶，减少来年越冬病虫源。'
      ]
    }
  ],
  principles: [
    {
      icon: '💧',
      title: '浇水原则',
      items: [
        '手指探土 3-5cm 干燥即浇，浇则浇透至 20-30cm 根系层，忌“半截水”。',
        '夏避正午（早 10 点前 / 晚 4 点后），冬选午间；雨后及时排涝。',
        '新栽苗木 1-3 个月缓苗期保持持续湿润，成活后转见干见湿。'
      ]
    },
    {
      icon: '🌿',
      title: '施肥原则',
      items: [
        '薄肥勤施，严禁浓肥、生肥烧根；按包装比例稀释。',
        '早春/秋末开环状沟施有机基肥；生长季追复合肥并浇水渗透。',
        '观花苗木花前增施磷钾肥，观叶植物适当补氮肥；雨天高温禁肥。'
      ]
    },
    {
      icon: '✂️',
      title: '修剪原则',
      items: [
        '修剪工具提前用 75% 酒精消毒，剪口贴近芽点上方约 0.5cm 斜切。',
        '球形/云片造型灌木坚持“勤剪轻剪”，每 1-2 个月轻修轮廓。',
        '剪下枝叶及时清运，病虫枝须单独装袋处置，防交叉传染。'
      ]
    },
    {
      icon: '🐛',
      title: '病虫害防治',
      items: [
        '预防为主，日常重点翻看叶背、嫩梢与枝干分叉处。',
        '优先人工摘除虫叶、刷除介壳虫；大面积发生时用低毒药剂。',
        '无风清晨/傍晚施药，避开人流高峰并设警示牌，穿戴防护装备。'
      ]
    }
  ],
  faqs: [
    { q: 'Q1：叶片发黄怎么办？', a: '先摸土查墒：土湿叶软、根有异味属积水烂根，应停水松土排涝；土干叶脆属缺水，应浇透水并遮荫。' },
    { q: 'Q2：新栽苗木如何缓苗？', a: '移栽后 1-3 个月保持湿润、适当遮荫，严禁施肥烧根；萌发新芽新叶即代表成活。' },
    { q: 'Q3：造型灌木修剪量如何把握？', a: '遵循“少量多次”，每次只剪当年新梢维持轮廓，切忌一刀剪到老枝导致难恢复。' },
    { q: 'Q4：连续阴雨或高温极端天气？', a: '连阴雨立即暂停浇水施肥并检查排水；持续高温早晚加密浇水并对耐阴植物叶面喷雾降温。' }
  ],
  safeties: [
    { q: '电动与高空作业', a: '操作绿篱剪、油锯、高枝剪须穿戴防护；高大乔木修剪使用稳固梯具并设警戒区，严禁单人攀树。' },
    { q: '带刺与敏感植物', a: '养护黄纹万年麻、金边露兜、三角梅务必戴防刺手套；汁液沾肤立即用清水冲洗。' },
    { q: '药肥规范管理', a: '农药化肥专库上锁、标签清晰；配药喷药戴口罩、手套、护目镜，作业后及时洗漱。' },
    { q: '常用作业工具', a: '水管/喷壶/水泵；手剪/绿篱剪/高枝剪/消毒酒精；施肥铲/量杯；防刺手套/护目镜/警示牌。' }
  ]
}

function deepClone(obj) {
  return JSON.parse(JSON.stringify(obj))
}

const loading = ref(false)
const saving = ref(false)
const editing = ref(false)
const updateTime = ref('')
const manualData = ref(deepClone(DEFAULT_MANUAL))
const draftData = ref(deepClone(DEFAULT_MANUAL))

const activeData = computed(() => (editing.value ? draftData.value : manualData.value))

const currentSeason = computed(() => {
  const m = new Date().getMonth() + 1
  if (m >= 3 && m <= 5) return 'spring'
  if (m >= 6 && m <= 8) return 'summer'
  if (m >= 9 && m <= 11) return 'autumn'
  return 'winter'
})

function normalizeManual(parsed) {
  return {
    seasons: Array.isArray(parsed?.seasons) && parsed.seasons.length ? parsed.seasons : deepClone(DEFAULT_MANUAL.seasons),
    principles: Array.isArray(parsed?.principles) ? parsed.principles : deepClone(DEFAULT_MANUAL.principles),
    faqs: Array.isArray(parsed?.faqs) ? parsed.faqs : deepClone(DEFAULT_MANUAL.faqs),
    safeties: Array.isArray(parsed?.safeties) ? parsed.safeties : deepClone(DEFAULT_MANUAL.safeties)
  }
}

async function loadManual() {
  loading.value = true
  try {
    const res = await greeningPlantApi.getManual()
    if (res?.contentJson) {
      manualData.value = normalizeManual(JSON.parse(res.contentJson))
    }
    updateTime.value = res?.updateTime || ''
  } catch {
    // 后端未配置时沿用默认手册
  } finally {
    loading.value = false
  }
}

function startEdit() {
  draftData.value = deepClone(manualData.value)
  editing.value = true
}

function cancelEdit() {
  editing.value = false
}

function resetToDefault() {
  draftData.value = deepClone(DEFAULT_MANUAL)
}

function addPrinciple() {
  draftData.value.principles.push({ icon: '🌱', title: '新养护准则', items: [''] })
}

async function saveManual() {
  saving.value = true
  try {
    const clean = {
      seasons: draftData.value.seasons.map((s) => ({
        ...s,
        points: (s.points || []).map((x) => String(x || '').trim()).filter(Boolean)
      })),
      principles: draftData.value.principles
        .filter((r) => String(r.title || '').trim())
        .map((r) => ({
          ...r,
          items: (r.items || []).map((x) => String(x || '').trim()).filter(Boolean)
        })),
      faqs: draftData.value.faqs.filter((x) => String(x.q || '').trim() || String(x.a || '').trim()),
      safeties: draftData.value.safeties.filter((x) => String(x.q || '').trim() || String(x.a || '').trim())
    }
    const res = await greeningPlantApi.saveManual({ contentJson: JSON.stringify(clean) })
    manualData.value = clean
    updateTime.value = res?.updateTime || ''
    editing.value = false
    ElMessage.success('四季养护手册已保存')
  } finally {
    saving.value = false
  }
}

onMounted(loadManual)
</script>

<style scoped>
.manual-wrap { display: flex; flex-direction: column; gap: 14px; }
.manual-bar {
  display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap;
  padding: 10px 14px; border-radius: 10px; border: 1px solid var(--el-border-color-lighter);
  background: var(--el-fill-color-blank);
}
.mb-left, .mb-right { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.mb-meta { font-size: 12px; color: var(--el-text-color-secondary); }

.season-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: 12px; }
.season-card {
  padding: 14px 16px; border-radius: 12px; border: 1px solid var(--el-border-color-lighter);
  background: var(--el-fill-color-blank); display: flex; flex-direction: column; gap: 8px;
}
.season-card.current { border: 2px solid #16a34a; background: #f0fdf4; box-shadow: 0 6px 18px rgba(22, 163, 74, 0.12); }
.sc-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.sc-title { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.sc-emoji { font-size: 18px; }
.sc-title strong { font-size: 15px; }
.sc-months { font-size: 12px; color: var(--el-text-color-secondary); }
.sc-focus { font-size: 12.5px; font-weight: 600; color: #15803d; }
.sc-list { margin: 0; padding-left: 18px; font-size: 12.5px; line-height: 1.7; color: var(--el-text-color-regular); }

.section-card {
  padding: 14px 16px; border-radius: 12px; border: 1px solid var(--el-border-color-lighter);
  background: var(--el-fill-color-blank);
}
.sec-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 12px; }
.sec-head h4 { margin: 0; font-size: 14.5px; color: var(--el-text-color-primary); }
.rules-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(240px, 1fr)); gap: 12px; }
.rule-box { padding: 12px; border-radius: 8px; background: var(--el-fill-color-lighter); display: flex; flex-direction: column; gap: 8px; }
.rb-head { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.rb-title { font-size: 13.5px; font-weight: 700; color: #166534; }
.rule-box ul { margin: 0; padding-left: 18px; font-size: 12.5px; line-height: 1.65; color: var(--el-text-color-regular); }

.bottom-two { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.qa-list { display: flex; flex-direction: column; gap: 10px; }
.qa-q { font-size: 13px; font-weight: 600; color: var(--el-text-color-primary); margin-bottom: 2px; }
.qa-a { font-size: 12.5px; line-height: 1.6; color: var(--el-text-color-regular); }

.edit-list { display: flex; flex-direction: column; gap: 6px; }
.edit-row { display: flex; align-items: flex-start; gap: 6px; }

@media (max-width: 900px) {
  .bottom-two { grid-template-columns: 1fr; }
}
</style>
