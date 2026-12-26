<template>
  <div class="page-container late-fee-page" v-loading="loading">
    <!-- 顶部 5 张执行指标卡 -->
    <div class="lf-kpi-grid">
      <div class="lf-kpi-card is-danger" :class="{ active: stageFilter === 'ACTIVE' }" @click="applyStageCard('ACTIVE')">
        <div class="kpi-top">
          <span class="kpi-label">当前动态滞纳金</span>
          <span class="kpi-pill danger">日增 +¥{{ money(summary.totalDailyIncrement) }}</span>
        </div>
        <div class="kpi-value">¥{{ money(summary.totalActiveLateFee) }}</div>
        <div class="kpi-foot">统计基准日 {{ todayText }} · 日利率 {{ ratePercentText(config.dailyRate) }}</div>
      </div>

      <div class="lf-kpi-card" :class="{ active: stageFilter === 'ALL' && receiptFilter === 'ALL' }" @click="resetQuickFilter">
        <div class="kpi-top">
          <span class="kpi-label">逾期未结清款项</span>
          <span class="kpi-pill info">{{ summary.overdueTenantCount || 0 }} 家租户</span>
        </div>
        <div class="kpi-value">{{ summary.activeOverdueCount || 0 }} <small>笔</small></div>
        <div class="kpi-foot">逾期欠费本金 ¥{{ money(summary.totalOverdueArrears) }}</div>
      </div>

      <div class="lf-kpi-card is-warn" :class="{ active: stageFilter === 'REMINDER' }" @click="applyStageCard('REMINDER')">
        <div class="kpi-top">
          <span class="kpi-label">催款函阶段</span>
          <span class="kpi-pill warn">超期第 {{ config.reminderDay || 1 }}~{{ Math.max((config.penaltyNoticeDay || 7) - 1, 1) }} 天</span>
        </div>
        <div class="kpi-value">{{ summary.reminderStageCount || 0 }} <small>笔</small></div>
        <div class="kpi-foot">建议发出《费用催款函》警示</div>
      </div>

      <div class="lf-kpi-card is-critical" :class="{ active: stageFilter === 'PENALTY_NOTICE' }" @click="applyStageCard('PENALTY_NOTICE')">
        <div class="kpi-top">
          <span class="kpi-label">滞纳金通知函阶段</span>
          <span class="kpi-pill danger">延误 ≥ {{ config.penaltyNoticeDay || 7 }} 天</span>
        </div>
        <div class="kpi-value">{{ summary.penaltyStageCount || 0 }} <small>笔</small></div>
        <div class="kpi-foot">建议发出《滞纳金通知函》</div>
      </div>

      <div class="lf-kpi-card is-ok" :class="{ active: receiptFilter === 'HAS_RECEIPT' }" @click="applyReceiptCard">
        <div class="kpi-top">
          <span class="kpi-label">关联回执 / 已消除</span>
          <span class="kpi-pill ok">回执 {{ summary.withReceiptCount || 0 }} 笔</span>
        </div>
        <div class="kpi-value">{{ summary.waivedCount || 0 }} <small>笔已消除</small></div>
        <div class="kpi-foot">累计已消除 ¥{{ money(summary.totalWaivedAmount) }}</div>
      </div>
    </div>

    <!-- 主工具栏与台账表格 -->
    <div class="table-card lf-table-card">
      <div class="lf-toolbar">
        <div class="lf-toolbar-left">
          <el-radio-group v-model="feeCategory" size="default" @change="load">
            <el-radio-button value="ALL">全部费用</el-radio-button>
            <el-radio-button value="RENT">租金</el-radio-button>
            <el-radio-button value="PROPERTY">物业管理费</el-radio-button>
            <el-radio-button value="UTILITY">水电及垃圾费</el-radio-button>
          </el-radio-group>

          <el-select v-model="stageFilter" size="default" style="width: 158px" @change="load">
            <el-option label="全部逾期/跟踪记录" value="ALL" />
            <el-option label="仅未结清计息中" value="ACTIVE" />
            <el-option :label="`催款函阶段(${config.reminderDay || 1}~${Math.max((config.penaltyNoticeDay || 7) - 1, 1)}天)`" value="REMINDER" />
            <el-option :label="`滞纳金函阶段(≥${config.penaltyNoticeDay || 7}天)`" value="PENALTY_NOTICE" />
            <el-option label="已手动消除滞纳金" value="WAIVED" />
            <el-option label="已结清(曾逾期)" value="SETTLED" />
          </el-select>

          <el-select v-model="receiptFilter" size="default" style="width: 132px" @change="load">
            <el-option label="全部回执状态" value="ALL" />
            <el-option label="已上传回执" value="HAS_RECEIPT" />
            <el-option label="未上传回执" value="NO_RECEIPT" />
          </el-select>

          <el-select v-model="periodFilter" size="default" style="width: 118px" @change="load">
            <el-option label="全部账期" value="ALL" />
            <el-option v-for="p in periods" :key="p" :label="p" :value="p" />
          </el-select>

          <el-input
            v-model.trim="keyword"
            placeholder="搜索租户 / 单元 / 单号"
            clearable
            style="width: 196px"
            @keyup.enter="load"
            @clear="load"
          />
          <el-button type="primary" plain @click="load"><el-icon><Search /></el-icon>查询</el-button>
        </div>

        <div class="lf-toolbar-right">
          <el-checkbox v-model="includeNotOverdue" @change="load" style="margin-right: 4px">含未逾期</el-checkbox>
          <el-button
            type="warning"
            plain
            :disabled="!selectedActiveRows.length"
            @click="openBatchWaive"
          >
            批量消除 ({{ selectedActiveRows.length }})
          </el-button>
          <el-button @click="openConfigDialog"><el-icon><Setting /></el-icon>滞纳金规则</el-button>
          <el-button plain @click="load"><el-icon><Refresh /></el-icon>刷新</el-button>
        </div>
      </div>

      <el-table
        ref="tableRef"
        :data="records"
        border
        stripe
        size="small"
        row-key="rowKey"
        @selection-change="onSelectionChange"
      >
        <el-table-column type="selection" width="42" align="center" />

        <el-table-column label="租户 / 单元" min-width="175" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="tenant-cell">
              <strong class="tenant-name">{{ row.tenantName }}</strong>
              <span v-if="row.unitName" class="unit-sub">{{ row.unitName }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="费用 / 账期" width="142">
          <template #default="{ row }">
            <div class="cat-period-cell">
              <el-tag :type="catTagType(row.feeCategory)" size="small" effect="plain">{{ row.categoryLabel }}</el-tag>
              <span class="period-txt">{{ row.period }}</span>
            </div>
            <div v-if="row.noticeNo" class="notice-no-sub">{{ row.noticeNo }}</div>
          </template>
        </el-table-column>

        <el-table-column label="应收 / 已收 / 欠费" width="160" align="right">
          <template #default="{ row }">
            <div class="amt-stack">
              <div class="amt-main" :class="Number(row.arrearsAmount) > 0 ? 'txt-danger' : 'txt-ok'">
                {{ Number(row.arrearsAmount) > 0 ? `欠 ¥${money(row.arrearsAmount)}` : '已结清' }}
              </div>
              <div class="amt-sub">
                应收 ¥{{ money(row.totalDue) }}<template v-if="Number(row.receivedAmount) > 0"> · 实收 ¥{{ money(row.receivedAmount) }}</template>
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="付款截止 / 逾期" width="152" align="center">
          <template #default="{ row }">
            <div class="due-cell">
              <span class="due-date">{{ row.dueDate || '-' }}</span>
              <el-tag
                v-if="row.overdueDays > 0"
                size="small"
                :type="row.overdueDays >= (config.penaltyNoticeDay || 7) ? 'danger' : 'warning'"
                effect="dark"
              >
                逾期 {{ row.overdueDays }} 天
              </el-tag>
              <el-tag v-else size="small" type="info" effect="plain">未逾期</el-tag>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="动态滞纳金" width="166" align="right">
          <template #default="{ row }">
            <template v-if="row.waived">
              <div class="late-fee-waived">
                <el-tag type="success" size="small" effect="plain">已手动消除</el-tag>
                <div class="waived-orig">原 ¥{{ money(row.waivedAmount ?? row.calculatedLateFee) }}</div>
                <div v-if="row.waivedReason" class="waived-reason" :title="`${row.waivedBy} ${row.waivedTime}：${row.waivedReason}`">
                  {{ row.waivedReason }}
                </div>
              </div>
            </template>
            <template v-else-if="row.settled">
              <div class="late-fee-settled">
                <span class="amt-zero">¥0.00</span>
                <div v-if="Number(row.calculatedLateFee) > 0" class="amt-sub">曾计 ¥{{ money(row.calculatedLateFee) }}</div>
              </div>
            </template>
            <template v-else>
              <div class="late-fee-live">
                <strong class="live-amt" :class="{ zero: Number(row.effectiveLateFee) <= 0 }">
                  ¥{{ money(row.effectiveLateFee) }}
                </strong>
                <div v-if="Number(row.dailyIncrement) > 0" class="daily-inc">
                  +¥{{ money(row.dailyIncrement) }}/天（{{ ratePercentText(row.dailyRate) }}）
                </div>
              </div>
            </template>
          </template>
        </el-table-column>

        <el-table-column label="关联缴费回执" min-width="195">
          <template #default="{ row }">
            <div v-if="row.receipts && row.receipts.length" class="receipt-cell">
              <div class="receipt-head">
                <el-tag type="success" size="small" effect="light">已传 {{ row.receipts.length }} 份回执</el-tag>
                <span v-if="row.latestReceiptTime" class="receipt-time">{{ row.latestReceiptTime }}</span>
              </div>
              <div class="receipt-chips">
                <button
                  v-for="f in row.receipts.slice(0, 2)"
                  :key="f.id"
                  type="button"
                  class="receipt-chip"
                  :title="f.originalName"
                  @click="previewReceipt(f)"
                >
                  📎 {{ f.originalName }}
                </button>
                <span v-if="row.receipts.length > 2" class="receipt-more" @click="previewReceipt(row.receipts[2])">
                  +{{ row.receipts.length - 2 }} 份
                </span>
              </div>
            </div>
            <div v-else class="receipt-empty">
              <el-tag type="info" size="small" effect="plain">未上传回执</el-tag>
              <el-button link type="primary" size="small" @click="jumpToSource(row)">去缴费页</el-button>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="催缴警示阶段 / 发函" width="175" align="center">
          <template #default="{ row }">
            <div class="stage-cell">
              <el-tag :type="stageTagType(row.stage)" size="small" effect="plain">{{ row.stageLabel }}</el-tag>
              <div class="letter-badges">
                <el-tag v-if="row.reminderSent" size="small" type="warning" effect="light" :title="`催款函发出时间：${row.reminderSentTime}`">
                  催款函已发
                </el-tag>
                <el-tag v-if="row.penaltyNoticeSent" size="small" type="danger" effect="light" :title="`滞纳金通知函发出时间：${row.penaltyNoticeSentTime}`">
                  滞纳金函已发
                </el-tag>
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="215" fixed="right" align="center">
          <template #default="{ row }">
            <div class="op-actions">
              <el-button
                v-if="!row.waived && !row.settled && row.overdueDays > 0"
                type="success"
                link
                size="small"
                @click="openSingleWaive(row)"
              >
                消除滞纳金
              </el-button>
              <el-popconfirm
                v-else-if="row.waived"
                title="撤销消除并恢复每日动态计息？"
                @confirm="doRestore(row)"
              >
                <template #reference>
                  <el-button type="warning" link size="small">恢复计息</el-button>
                </template>
              </el-popconfirm>

              <el-button
                v-if="!row.settled && row.overdueDays >= (config.penaltyNoticeDay || 7)"
                type="danger"
                link
                size="small"
                @click="openLetterDialog(row, 'PENALTY_NOTICE')"
              >
                滞纳金函
              </el-button>
              <el-button
                v-else-if="!row.settled && row.overdueDays >= (config.reminderDay || 1)"
                type="warning"
                link
                size="small"
                @click="openLetterDialog(row, 'REMINDER')"
              >
                催款函
              </el-button>

              <el-button type="primary" link size="small" @click="openOverrideDialog(row)">调期限</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <el-empty v-if="!loading && !records.length" description="当前筛选条件下暂无逾期滞纳金记录" :image-size="72" />
    </div>

    <!-- 手动消除滞纳金弹窗 -->
    <el-dialog v-model="waiveDlg.visible" :title="waiveDlg.batch ? `批量消除滞纳金（${waiveDlg.items.length} 笔）` : '手动消除滞纳金'" width="460px" destroy-on-close>
      <div v-if="!waiveDlg.batch && waiveDlg.row" class="waive-summary-box">
        <div><strong>{{ waiveDlg.row.tenantName }}</strong> · {{ waiveDlg.row.period }} {{ waiveDlg.row.categoryLabel }}</div>
        <div class="ws-amt">当前动态滞纳金：<b>¥{{ money(waiveDlg.row.effectiveLateFee) }}</b>（逾期 {{ waiveDlg.row.overdueDays }} 天）</div>
      </div>
      <el-form label-width="86px" style="margin-top: 12px">
        <el-form-item label="消除原因">
          <el-input
            v-model="waiveDlg.reason"
            type="textarea"
            :rows="3"
            placeholder="例如：租户已沟通承诺付款 / 已补交本金免收滞纳金 / 仅作警示"
          />
        </el-form-item>
        <el-form-item label="快捷原因">
          <div class="quick-reasons">
            <el-tag v-for="r in QUICK_WAIVE_REASONS" :key="r" size="small" class="qr-tag" @click="waiveDlg.reason = r">{{ r }}</el-tag>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="waiveDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="waiveDlg.saving" @click="confirmWaive">确认消除（归零）</el-button>
      </template>
    </el-dialog>

    <!-- 滞纳金规则设置弹窗 -->
    <el-dialog v-model="cfgDlg.visible" title="滞纳金计息与发函规则设置" width="540px" destroy-on-close>
      <el-form :model="cfgDlg.form" label-width="136px">
        <el-form-item label="日滞纳金率">
          <div class="cfg-rate-wrap">
            <el-input
              v-model.trim="cfgDlg.ratePercentStr"
              placeholder="直接输入数字，如 0.05"
              style="width: 210px"
            >
              <template #append>% / 天</template>
            </el-input>
            <div class="cfg-rate-presets">
              <el-button size="small" @click="cfgDlg.ratePercentStr = '0.05'">万五 (0.05%)</el-button>
              <el-button size="small" @click="cfgDlg.ratePercentStr = '0.1'">千一 (0.1%)</el-button>
              <el-button size="small" @click="cfgDlg.ratePercentStr = '0.3'">千三 (0.3%)</el-button>
            </div>
          </div>
        </el-form-item>
        <el-form-item label="催款函触发天数">
          <div class="cfg-inline-row">
            <el-input v-model.trim="cfgDlg.form.reminderDay" placeholder="如 1" style="width: 140px">
              <template #append>天</template>
            </el-input>
            <span class="cfg-inline-note">超期第 N 天起触发催款函</span>
          </div>
        </el-form-item>
        <el-form-item label="滞纳金函触发天数">
          <div class="cfg-inline-row">
            <el-input v-model.trim="cfgDlg.form.penaltyNoticeDay" placeholder="如 7" style="width: 140px">
              <template #append>天</template>
            </el-input>
            <span class="cfg-inline-note">延误第 N 天起触发滞纳金通知函</span>
          </div>
        </el-form-item>
        <el-form-item label="免计宽限天数">
          <div class="cfg-inline-row">
            <el-input v-model.trim="cfgDlg.form.startAfterDays" placeholder="如 0" style="width: 140px">
              <template #append>天</template>
            </el-input>
            <span class="cfg-inline-note">0 = 超期第 1 天即动态累计</span>
          </div>
        </el-form-item>
        <el-form-item label="计息基数">
          <el-radio-group v-model="cfgDlg.form.calcBasis">
            <el-radio value="ARREARS">按当前未缴欠费本金</el-radio>
            <el-radio value="TOTAL_DUE">按原应收总额</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cfgDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="cfgDlg.saving" @click="saveConfig">保存规则</el-button>
      </template>
    </el-dialog>

    <!-- 单笔截止日/利率微调弹窗 -->
    <el-dialog v-model="overrideDlg.visible" title="调整单笔付款截止日 / 专属日利率" width="460px" destroy-on-close>
      <el-form label-width="115px">
        <el-form-item label="账单信息">
          <span>{{ overrideDlg.row?.tenantName }} · {{ overrideDlg.row?.period }} {{ overrideDlg.row?.categoryLabel }}</span>
        </el-form-item>
        <el-form-item label="付款截止日">
          <el-date-picker
            v-model="overrideDlg.dueDateOverride"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="留空则沿用账期/抬头截止日"
            clearable
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="专属日利率">
          <div class="cfg-inline-row">
            <el-input
              v-model.trim="overrideDlg.ratePercentStr"
              placeholder="留空沿用全局，如 0.05"
              clearable
              style="width: 210px"
            >
              <template #append>% / 天</template>
            </el-input>
            <el-button v-if="overrideDlg.ratePercentStr" link type="info" @click="overrideDlg.ratePercentStr = ''">
              恢复全局
            </el-button>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="overrideDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="overrideDlg.saving" @click="saveOverride">保存</el-button>
      </template>
    </el-dialog>

    <!-- 催款函 / 滞纳金通知函生成与打印弹窗 -->
    <el-dialog v-model="letterDlg.visible" :title="letterDlg.type === 'PENALTY_NOTICE' ? '生成滞纳金通知函' : '生成费用催款函'" width="740px" destroy-on-close>
      <el-form label-width="86px" v-loading="letterDlg.loadingTemplates">
        <el-form-item label="函件类型">
          <el-radio-group v-model="letterDlg.type" size="small" @change="onLetterTypeChange">
            <el-radio-button value="REMINDER">费用催款函（超期第1天）</el-radio-button>
            <el-radio-button value="PENALTY_NOTICE">滞纳金通知函（延误第7天）</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="公文模板">
          <div style="display: flex; align-items: center; gap: 8px; width: 100%">
            <el-select
              v-model="letterDlg.templateId"
              placeholder="自动匹配公文管理模板"
              style="flex: 1"
              @change="rebuildLetterContent"
            >
              <el-option
                v-for="t in oaTemplates"
                :key="t.id"
                :label="t.name"
                :value="t.id"
              />
            </el-select>
            <el-button size="small" @click="refreshOaTemplates(true)">同步最新模板</el-button>
          </div>
        </el-form-item>
        <el-form-item label="公文标题">
          <el-input v-model="letterDlg.title" />
        </el-form-item>
        <el-form-item label="函件正文">
          <el-input v-model="letterDlg.content" type="textarea" :rows="13" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="copyLetter">复制正文</el-button>
        <el-button @click="printLetter">直接打印</el-button>
        <el-button type="warning" plain :loading="letterDlg.saving" @click="submitLetter(false)">仅标记已发</el-button>
        <el-button type="primary" :loading="letterDlg.saving" @click="submitLetter(true)">保存至公文管理并去套红盖章</el-button>
      </template>
    </el-dialog>

    <!-- 回执原件预览弹窗 -->
    <FilePreviewDialog v-model="previewDlg.visible" :file="previewDlg.file" />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh, Search, Setting } from '@element-plus/icons-vue'
import { lateFeeApi } from '@/api/energy'
import { documentApi } from '@/api/oa'
import FilePreviewDialog from '@/views/energy/components/FilePreviewDialog.vue'

const router = useRouter()
const loading = ref(false)
const todayText = ref('')
const config = reactive({
  dailyRate: 0.0005,
  reminderDay: 1,
  penaltyNoticeDay: 7,
  startAfterDays: 0,
  calcBasis: 'ARREARS'
})
const summary = reactive({
  totalActiveLateFee: 0,
  totalDailyIncrement: 0,
  totalOverdueArrears: 0,
  totalWaivedAmount: 0,
  activeOverdueCount: 0,
  overdueTenantCount: 0,
  reminderStageCount: 0,
  penaltyStageCount: 0,
  waivedCount: 0,
  withReceiptCount: 0
})

const periods = ref([])
const records = ref([])
const feeCategory = ref('ALL')
const stageFilter = ref('ALL')
const receiptFilter = ref('ALL')
const periodFilter = ref('ALL')
const keyword = ref('')
const includeNotOverdue = ref(false)
const selectedRows = ref([])
const tableRef = ref(null)

const selectedActiveRows = computed(() =>
  selectedRows.value.filter(r => !r.waived && !r.settled && Number(r.overdueDays) > 0)
)

const QUICK_WAIVE_REASONS = [
  '仅作警示，租户已承诺近期结清',
  '租户已上传回执核销本金，免收滞纳金',
  '领导审批同意豁免本次滞纳金',
  '合同约定宽限期内免计'
]

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

function ratePercentText(rate) {
  const pct = Number(rate || 0) * 100
  return `${pct.toFixed(pct < 0.1 ? 2 : 2)}%/天`
}

function catTagType(cat) {
  if (cat === 'RENT') return 'primary'
  if (cat === 'PROPERTY') return 'success'
  return 'warning'
}

function stageTagType(stage) {
  if (stage === 'PENALTY_NOTICE') return 'danger'
  if (stage === 'REMINDER') return 'warning'
  if (stage === 'WAIVED' || stage === 'SETTLED') return 'success'
  return 'info'
}

async function load() {
  loading.value = true
  try {
    const res = await lateFeeApi.list({
      feeCategory: feeCategory.value,
      stage: stageFilter.value,
      receiptFilter: receiptFilter.value,
      period: periodFilter.value,
      keyword: keyword.value || undefined,
      includeNotOverdue: includeNotOverdue.value
    })
    todayText.value = res?.today || ''
    if (res?.config) Object.assign(config, res.config)
    if (res?.summary) Object.assign(summary, res.summary)
    periods.value = res?.periods || []
    records.value = (res?.records || []).map(r => ({
      ...r,
      rowKey: `${r.mode}:${r.noticeId}`
    }))
  } finally {
    loading.value = false
  }
}

function onSelectionChange(rows) {
  selectedRows.value = rows || []
}

function applyStageCard(stage) {
  receiptFilter.value = 'ALL'
  stageFilter.value = stageFilter.value === stage ? 'ALL' : stage
  load()
}

function applyReceiptCard() {
  stageFilter.value = 'ALL'
  receiptFilter.value = receiptFilter.value === 'HAS_RECEIPT' ? 'ALL' : 'HAS_RECEIPT'
  load()
}

function resetQuickFilter() {
  stageFilter.value = 'ALL'
  receiptFilter.value = 'ALL'
  load()
}

function jumpToSource(row) {
  if (row.mode === 'lease') {
    router.push({ path: '/energy/rent', query: { tab: row.feeCategory === 'PROPERTY' ? 'PROPERTY' : 'RENT', period: row.period } })
  } else {
    router.push({ path: '/energy/summary', query: { period: row.period } })
  }
}

// ---------- 回执预览 ----------
const previewDlg = reactive({ visible: false, file: null })
function previewReceipt(file) {
  previewDlg.file = file
  previewDlg.visible = true
}

// ---------- 手动消除 & 恢复 ----------
const waiveDlg = reactive({ visible: false, batch: false, row: null, items: [], reason: '', saving: false })

function openSingleWaive(row) {
  waiveDlg.batch = false
  waiveDlg.row = row
  waiveDlg.items = [{ mode: row.mode, noticeId: row.noticeId }]
  waiveDlg.reason = '仅作警示，租户已承诺近期结清'
  waiveDlg.visible = true
}

function openBatchWaive() {
  waiveDlg.batch = true
  waiveDlg.row = null
  waiveDlg.items = selectedActiveRows.value.map(r => ({ mode: r.mode, noticeId: r.noticeId }))
  waiveDlg.reason = '物业批量手动消除滞纳金（仅作警示）'
  waiveDlg.visible = true
}

async function confirmWaive() {
  waiveDlg.saving = true
  try {
    await lateFeeApi.waive({
      items: waiveDlg.items,
      reason: waiveDlg.reason
    })
    ElMessage.success(waiveDlg.batch ? `已消除 ${waiveDlg.items.length} 笔滞纳金` : '滞纳金已手动消除')
    waiveDlg.visible = false
    await load()
  } finally {
    waiveDlg.saving = false
  }
}

async function doRestore(row) {
  await lateFeeApi.restore({ mode: row.mode, noticeId: row.noticeId })
  ElMessage.success('已恢复动态计息')
  await load()
}

// ---------- 规则配置 ----------
const cfgDlg = reactive({
  visible: false,
  saving: false,
  ratePercentStr: '0.05',
  form: { reminderDay: '1', penaltyNoticeDay: '7', startAfterDays: '0', calcBasis: 'ARREARS' }
})

function formatRateStr(decimalRate) {
  const num = Number((Number(decimalRate || 0.0005) * 100).toFixed(4))
  return String(num)
}

function openConfigDialog() {
  cfgDlg.ratePercentStr = formatRateStr(config.dailyRate)
  cfgDlg.form = {
    reminderDay: String(Number(config.reminderDay || 1)),
    penaltyNoticeDay: String(Number(config.penaltyNoticeDay || 7)),
    startAfterDays: String(Number(config.startAfterDays || 0)),
    calcBasis: config.calcBasis || 'ARREARS'
  }
  cfgDlg.visible = true
}

async function saveConfig() {
  const ratePct = Number(cfgDlg.ratePercentStr)
  if (!Number.isFinite(ratePct) || ratePct < 0 || ratePct > 5) {
    return ElMessage.warning('请输入 0 ~ 5 之间的日滞纳金率数字（例如 0.05 表示万分之五）')
  }
  const reminderDay = Math.max(1, parseInt(cfgDlg.form.reminderDay, 10) || 1)
  const penaltyNoticeDay = Math.max(reminderDay, parseInt(cfgDlg.form.penaltyNoticeDay, 10) || 7)
  const startAfterDays = Math.max(0, parseInt(cfgDlg.form.startAfterDays, 10) || 0)

  cfgDlg.saving = true
  try {
    await lateFeeApi.updateConfig({
      reminderDay,
      penaltyNoticeDay,
      startAfterDays,
      calcBasis: cfgDlg.form.calcBasis,
      dailyRate: Number((ratePct / 100).toFixed(6))
    })
    ElMessage.success('滞纳金规则已更新，台账金额已重新动态计算')
    cfgDlg.visible = false
    await load()
  } finally {
    cfgDlg.saving = false
  }
}

// ---------- 单笔截止日/利率调整 ----------
const overrideDlg = reactive({
  visible: false,
  saving: false,
  row: null,
  dueDateOverride: '',
  ratePercentStr: ''
})

function openOverrideDialog(row) {
  overrideDlg.row = row
  overrideDlg.dueDateOverride = row.dueDateOverride || row.dueDate || ''
  overrideDlg.ratePercentStr = row.dailyRateOverride != null ? formatRateStr(row.dailyRateOverride) : ''
  overrideDlg.visible = true
}

async function saveOverride() {
  let dailyRateOverride = null
  if (overrideDlg.ratePercentStr !== '') {
    const ratePct = Number(overrideDlg.ratePercentStr)
    if (!Number.isFinite(ratePct) || ratePct < 0 || ratePct > 5) {
      return ElMessage.warning('专属日利率请输入 0 ~ 5 之间的数字')
    }
    dailyRateOverride = Number((ratePct / 100).toFixed(6))
  }
  overrideDlg.saving = true
  try {
    await lateFeeApi.override({
      mode: overrideDlg.row.mode,
      noticeId: overrideDlg.row.noticeId,
      dueDateOverride: overrideDlg.dueDateOverride || null,
      dailyRateOverride
    })
    ElMessage.success('已更新单笔截止日/利率')
    overrideDlg.visible = false
    await load()
  } finally {
    overrideDlg.saving = false
  }
}

// ---------- 催款函 / 滞纳金通知函（实时读取公文管理模板库 + 自动填入当前账单数据） ----------
const oaTemplates = ref([])
const oaDocConfig = reactive({
  redHeaderOrg: 'DIPARK数智云仓产业园物业服务中心',
  signOrg: 'DIPARK数智云仓产业园物业服务中心'
})

const letterDlg = reactive({
  visible: false,
  loadingTemplates: false,
  saving: false,
  row: null,
  type: 'REMINDER',
  templateId: null,
  title: '',
  content: ''
})

function formatPeriodCn(period) {
  const m = String(period || '').match(/^(\d{4})-(\d{2})$/)
  return m ? `${m[1]}年${m[2]}月` : (period || '')
}

function formatDateCn(iso) {
  const m = String(iso || '').match(/^(\d{4})-(\d{2})-(\d{2})$/)
  return m ? `${m[1]}年${m[2]}月${m[3]}日` : (iso || '')
}

function addDaysIso(iso, days) {
  const d = iso ? new Date(`${iso}T00:00:00`) : new Date()
  if (Number.isNaN(d.getTime())) return iso || ''
  d.setDate(d.getDate() + days)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

function formatReadableRate(rate) {
  const num = Number(rate || config.dailyRate || 0.0005)
  const pct = Number((num * 100).toFixed(4))
  if (Math.abs(pct - 0.05) < 1e-6) return '万分之五（0.05%）'
  if (Math.abs(pct - 0.1) < 1e-6) return '千分之一（0.1%）'
  if (Math.abs(pct - 0.3) < 1e-6) return '千分之三（0.3%）'
  return `${pct}%`
}

function matchDefaultTemplate(type) {
  const list = oaTemplates.value || []
  if (!list.length) return null
  if (type === 'PENALTY_NOTICE') {
    return list.find(t => String(t.name || '').includes('滞纳金')) || list[0]
  }
  return list.find(t => String(t.name || '').includes('催款') || String(t.name || '').includes('催告')) || list[0]
}

function fillTemplatePlaceholders(rawText, r) {
  if (!rawText) return ''
  let text = String(rawText).replace(/\\n/g, '\n')
  const today = todayText.value || new Date().toISOString().slice(0, 10)
  const todayCn = formatDateCn(today)
  const payByIso = addDaysIso(today, 3)
  const payByCn = formatDateCn(payByIso)
  const dueDate = r.dueDate || '账期截止日'
  const dueDateCn = formatDateCn(r.dueDate) || dueDate
  const unit = r.unitName || '园区承租物业'
  const periodCn = formatPeriodCn(r.period)
  const rateText = formatReadableRate(r.dailyRate)
  const totalWithLate = money(Number(r.arrearsAmount || 0) + Number(r.effectiveLateFee || 0))
  const rentAmt = r.feeCategory === 'RENT' ? money(r.arrearsAmount) : '0.00'
  const propAmt = r.feeCategory === 'PROPERTY' ? money(r.arrearsAmount) : '0.00'
  const utilAmt = r.feeCategory === 'UTILITY' ? money(r.arrearsAmount) : '0.00'

  // 1) 显式变量占位符 {{...}}
  const vars = {
    '租户名称': r.tenantName || '',
    '租户公司全称': r.tenantName || '',
    '承租单元': unit,
    '房号/仓区': unit,
    '账期': r.period || '',
    '账期中文': periodCn,
    '费用类别': r.categoryLabel || '',
    '通知单号': r.noticeNo || '',
    '合同编号': r.noticeNo || '',
    '应收总额': money(r.totalDue),
    '已收金额': money(r.receivedAmount),
    '欠费本金': money(r.arrearsAmount),
    '付款截止日': dueDate,
    '今天': today,
    '当前日期': today,
    '逾期天数': String(r.overdueDays ?? 0),
    '日利率': rateText,
    '滞纳金': money(r.effectiveLateFee),
    '动态滞纳金': money(r.effectiveLateFee),
    '每日新增': money(r.dailyIncrement),
    '本息合计': totalWithLate
  }
  text = text.replace(/\{\{\s*([^}]+?)\s*\}\}/g, (_, k) => (k in vars ? vars[k] : `{{${k}}}`))

  // 2) 公文模板库自带的中文【...】占位符（保持用户在模板管理中改写的其余文字原样不变）
  text = text
    .replace(/【填写租户公司全称】|【租户公司全称】|【租户名称】/g, r.tenantName || '')
    .replace(/【填写房号\/仓区】|【房号\/仓区】|【承租单元】/g, unit)
    .replace(/【XXXX年XX月】|【账期中文】/g, periodCn)
    .replace(/【XXXX-XX】|【账期】/g, r.period || '')
    .replace(/【费用类别】/g, r.categoryLabel || '')
    .replace(/【填写合同编号】|【合同编号】|【通知单号】/g, r.noticeNo || '合同台账')
    .replace(/【万分之五】|【日利率】/g, rateText)
    .replace(/(逾期\s*)【X】(\s*天)/g, `$1${r.overdueDays ?? 0}$2`)
    .replace(/【逾期天数】/g, String(r.overdueDays ?? 0))

  // 上下文日期占位符替换
  text = text
    .replace(/(截止日(?:期)?为\s*)【XXXX-XX-XX】/g, `$1${dueDate}`)
    .replace(/(截止日(?:期)?为\s*)【XXXX年XX月XX日】/g, `$1${dueDateCn}`)
    .replace(/(截至\s*)【XXXX-XX-XX】/g, `$1${today}`)
    .replace(/(截至\s*)【XXXX年XX月XX日】/g, `$1${todayCn}`)
    .replace(/(即\s*)【XXXX年XX月XX日】/g, `$1${payByCn}`)
    .replace(/(即\s*)【XXXX-XX-XX】/g, `$1${payByIso}`)
    .replace(/【XXXX-XX-XX】/g, today)
    .replace(/【XXXX年XX月XX日】/g, todayCn)

  // 上下文金额占位符替换（催告函分项 & 滞纳金函四项金额）
  text = text
    .replace(/(租金[：:]\s*人民币\s*)【XXXX\.XX】/g, `$1${rentAmt}`)
    .replace(/(物业管理费[：:]\s*人民币\s*)【XXXX\.XX】/g, `$1${propAmt}`)
    .replace(/(水电及垃圾处理费[：:]\s*人民币\s*)【XXXX\.XX】/g, `$1${utilAmt}`)
    .replace(/(以上合计人民币\s*)【XXXX\.XX】/g, `$1${money(r.arrearsAmount)}`)
    .replace(/(共计人民币\s*)【XXXX\.XX】/g, `$1${money(r.totalDue)}`)
    .replace(/(尚欠本金人民币\s*)【XXXX\.XX】/g, `$1${money(r.arrearsAmount)}`)
    .replace(/(滞纳金(?:为)?人民币\s*)【XXXX\.XX】/g, `$1${money(r.effectiveLateFee)}`)
    .replace(/(每日新增约?人民币\s*)【X+\.XX】/g, `$1${money(r.dailyIncrement)}`)
    .replace(/(本息合计(?:人民币)?\s*)【XXXX\.XX】/g, `$1${totalWithLate}`)
    .replace(/【XXXX\.XX】/g, money(r.arrearsAmount))
    .replace(/【XX\.XX】/g, money(r.dailyIncrement))

  return text
}

async function refreshOaTemplates(showToast = false) {
  letterDlg.loadingTemplates = true
  try {
    const [tpls, cfg] = await Promise.all([
      documentApi.listTemplates('TENANT_OUT'),
      documentApi.getConfig().catch(() => null)
    ])
    oaTemplates.value = Array.isArray(tpls) ? tpls : []
    if (cfg?.redHeaderOrg) oaDocConfig.redHeaderOrg = cfg.redHeaderOrg
    if (cfg?.signOrg) oaDocConfig.signOrg = cfg.signOrg

    const currentValid = oaTemplates.value.some(t => t.id === letterDlg.templateId)
    if (!currentValid) {
      const matched = matchDefaultTemplate(letterDlg.type)
      letterDlg.templateId = matched ? matched.id : null
    }
    rebuildLetterContent()
    if (showToast) ElMessage.success('已同步公文管理最新模板')
  } finally {
    letterDlg.loadingTemplates = false
  }
}

async function openLetterDialog(row, type) {
  letterDlg.row = row
  letterDlg.type = type
  letterDlg.templateId = null
  letterDlg.visible = true
  await refreshOaTemplates(false)
}

function onLetterTypeChange() {
  const matched = matchDefaultTemplate(letterDlg.type)
  letterDlg.templateId = matched ? matched.id : null
  rebuildLetterContent()
}

function ensureCategoryInLetterTitle(renderedTitle, rawTemplate, r) {
  let title = String(renderedTitle || '').trim()
  const cat = String(r?.categoryLabel || '').trim()
  if (!title || !cat) return title
  const raw = String(rawTemplate || '')
  const hasExplicitPlaceholder = raw.includes('【费用类别】') || /\{\{\s*费用类别\s*\}\}/.test(raw)
  if (!hasExplicitPlaceholder) {
    title = title
      .replace(/(?:物业管理费|物业费|租金|水电及垃圾费|水电费)?逾期费用/g, `${cat}逾期`)
      .replace(/(?:物业管理费|物业费|租金|水电及垃圾费|水电费)逾期/g, `${cat}逾期`)
      .replace(/租赁及相关费用/g, cat)
  }
  const hasCat = title.includes(cat)
    || (r.feeCategory === 'PROPERTY' && title.includes('物业费'))
    || (r.feeCategory === 'UTILITY' && title.includes('水电'))
  if (!hasCat) {
    if (title.includes('逾期')) {
      title = title.replace('逾期', `${cat}逾期`)
    } else if (title.endsWith('的通知函')) {
      title = title.replace(/的通知函$/, `（${cat}）的通知函`)
    } else {
      title = `${title}（${cat}）`
    }
  }
  return title
}

function rebuildLetterContent() {
  const r = letterDlg.row
  if (!r) return
  const tpl = (oaTemplates.value || []).find(t => t.id === letterDlg.templateId)
  if (tpl) {
    const rawTitle = tpl.titleTemplate || tpl.name || ''
    letterDlg.title = ensureCategoryInLetterTitle(fillTemplatePlaceholders(rawTitle, r), rawTitle, r)
    letterDlg.content = fillTemplatePlaceholders(tpl.contentTemplate || '', r)
    return
  }
  // 兜底：若公文管理模板库为空时使用默认文案
  const unit = r.unitName ? `（承租单元：${r.unitName}）` : ''
  const rateText = formatReadableRate(r.dailyRate)
  const periodCn = formatPeriodCn(r.period)
  if (letterDlg.type === 'PENALTY_NOTICE') {
    letterDlg.title = `关于${periodCn}${r.categoryLabel}逾期计收滞纳金的通知函`
    letterDlg.content = `${r.tenantName}：\n\n    贵司承租本园区物业${unit}应付 ${r.period} 账期${r.categoryLabel}共计人民币 ${money(r.totalDue)} 元，约定付款截止日为 ${r.dueDate || '账期截止日'}。截至 ${todayText.value}，贵司尚欠本金人民币 ${money(r.arrearsAmount)} 元，已逾期 ${r.overdueDays} 天。\n\n    依据合同约定，按日 ${rateText} 计收滞纳金。截至本日，累计动态滞纳金为人民币 ${money(r.effectiveLateFee)} 元（每日新增约人民币 ${money(r.dailyIncrement)} 元）。\n\n    请贵司务必于收到本函后 3 个工作日内结清上述款项。\n\n    特此函告。`
  } else {
    letterDlg.title = `关于限期缴清${periodCn}${r.categoryLabel}的催款函`
    letterDlg.content = `${r.tenantName}：\n\n    贵司承租本园区物业${unit}应付 ${r.period} 账期${r.categoryLabel}共计人民币 ${money(r.totalDue)} 元，付款截止日为 ${r.dueDate || '账期截止日'}。截至 ${todayText.value}，已逾期 ${r.overdueDays} 天，尚欠本金人民币 ${money(r.arrearsAmount)} 元。\n\n    请贵司于收到本函之日起 3 个工作日内结清上述欠款。\n\n    特此函告。`
  }
}

async function copyLetter() {
  try {
    await navigator.clipboard.writeText(`${letterDlg.title}\n\n${letterDlg.content}`)
    ElMessage.success('函件正文已复制到剪贴板')
  } catch {
    ElMessage.warning('复制失败，请手动选中复制')
  }
}

function printLetter() {
  const win = window.open('', '_blank', 'width=820,height=920')
  if (!win) return ElMessage.warning('请允许浏览器弹出打印窗口')
  const esc = (s) => String(s || '').replace(/[&<>]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]))
  win.document.write(`<!doctype html><html><head><meta charset="utf-8"><title>${esc(letterDlg.title)}</title>
    <style>
      body{font-family:"FangSong","STFangsong","SimSun",serif;padding:48px 56px;color:#111;line-height:2;}
      .hdr{text-align:center;color:#c8161d;font-size:26px;font-weight:700;letter-spacing:2px;border-bottom:3px double #c8161d;padding-bottom:14px;margin-bottom:26px;}
      h1{text-align:center;font-size:22px;margin:0 0 24px;}
      .body{white-space:pre-wrap;font-size:16px;}
      .sign{margin-top:48px;text-align:right;font-size:16px;}
    </style></head><body>
    <div class="hdr">${esc(oaDocConfig.redHeaderOrg)}文件</div>
    <h1>${esc(letterDlg.title)}</h1>
    <div class="body">${esc(letterDlg.content)}</div>
    <div class="sign">${esc(oaDocConfig.signOrg)}<br/>${esc(todayText.value)}</div>
    </body></html>`)
  win.document.close()
  win.focus()
  win.print()
}

async function submitLetter(createOaDoc) {
  letterDlg.saving = true
  try {
    const res = await lateFeeApi.recordLetter({
      mode: letterDlg.row.mode,
      noticeId: letterDlg.row.noticeId,
      letterType: letterDlg.type,
      createOaDoc,
      title: letterDlg.title,
      content: letterDlg.content
    })
    letterDlg.visible = false
    await load()
    if (createOaDoc) {
      const no = res?.docNo ? `（${res.docNo}）` : ''
      ElMessage.success(`已生成红头公文草稿${no}，正在前往公文管理套红盖章`)
      router.push('/oa/document')
    } else {
      ElMessage.success('已标记发函记录')
    }
  } finally {
    letterDlg.saving = false
  }
}

onMounted(load)
</script>

<style scoped>
.late-fee-page {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.lf-kpi-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
}

.lf-kpi-card {
  background: var(--bg-card, #fff);
  border: 1px solid var(--border-color, #e5e7eb);
  border-radius: 12px;
  padding: 14px 16px;
  cursor: pointer;
  transition: border-color 0.2s, box-shadow 0.2s, transform 0.15s;
}

.lf-kpi-card:hover {
  transform: translateY(-1px);
  border-color: var(--primary, #2563eb);
  box-shadow: 0 6px 18px rgba(15, 23, 42, 0.06);
}

.lf-kpi-card.active {
  border-color: var(--primary, #2563eb);
  box-shadow: 0 0 0 2px rgba(37, 99, 235, 0.14);
}

.lf-kpi-card.is-danger .kpi-value { color: #dc2626; }
.lf-kpi-card.is-warn .kpi-value { color: #d97706; }
.lf-kpi-card.is-critical .kpi-value { color: #b91c1c; }
.lf-kpi-card.is-ok .kpi-value { color: #059669; }

.kpi-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.kpi-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-secondary, #475569);
}

.kpi-pill {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 7px;
  border-radius: 999px;
}

.kpi-pill.danger { background: #fef2f2; color: #dc2626; }
.kpi-pill.warn { background: #fffbeb; color: #d97706; }
.kpi-pill.ok { background: #ecfdf5; color: #059669; }
.kpi-pill.info { background: #eff6ff; color: #2563eb; }

.kpi-value {
  margin-top: 8px;
  font-size: 24px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
}

.kpi-value small {
  font-size: 13px;
  font-weight: 500;
  color: var(--text-secondary, #64748b);
}

.kpi-foot {
  margin-top: 6px;
  font-size: 12px;
  color: var(--text-secondary, #64748b);
}

.lf-table-card {
  padding: 16px;
}

.lf-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 14px;
}

.lf-toolbar-left,
.lf-toolbar-right {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.tenant-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.tenant-name {
  font-size: 13px;
  color: var(--text-primary, #0f172a);
}

.unit-sub,
.notice-no-sub,
.amt-sub {
  font-size: 11.5px;
  color: var(--text-secondary, #64748b);
}

.cat-period-cell {
  display: flex;
  align-items: center;
  gap: 6px;
}

.period-txt {
  font-size: 12.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.amt-stack {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-variant-numeric: tabular-nums;
}

.amt-main { font-weight: 700; font-size: 13px; }
.txt-danger { color: #dc2626; }
.txt-ok { color: #059669; }

.due-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
}

.due-date {
  font-size: 12.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.late-fee-live {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  font-variant-numeric: tabular-nums;
}

.live-amt {
  font-size: 15px;
  color: #dc2626;
}

.live-amt.zero {
  color: #94a3b8;
}

.daily-inc {
  font-size: 11.5px;
  color: #b45309;
  font-weight: 500;
}

.late-fee-waived {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
}

.waived-orig {
  font-size: 11.5px;
  color: #94a3b8;
  text-decoration: line-through;
}

.waived-reason {
  font-size: 11px;
  color: #64748b;
  max-width: 150px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.amt-zero {
  color: #059669;
  font-weight: 600;
}

.receipt-cell {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.receipt-head {
  display: flex;
  align-items: center;
  gap: 6px;
}

.receipt-time {
  font-size: 11px;
  color: #64748b;
}

.receipt-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.receipt-chip {
  max-width: 185px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  border: 1px solid #bfdbfe;
  background: #eff6ff;
  color: #1d4ed8;
  border-radius: 6px;
  padding: 2px 7px;
  font-size: 11.5px;
  cursor: pointer;
}

.receipt-chip:hover {
  background: #dbeafe;
}

.receipt-more {
  font-size: 11.5px;
  color: #2563eb;
  cursor: pointer;
  align-self: center;
}

.receipt-empty {
  display: flex;
  align-items: center;
  gap: 6px;
}

.stage-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
}

.letter-badges {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 4px;
}

.op-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 4px;
}

.waive-summary-box {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 10px 12px;
  font-size: 13px;
}

.ws-amt {
  margin-top: 4px;
  color: #475569;
}

.ws-amt b {
  color: #dc2626;
}

.quick-reasons {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.qr-tag {
  cursor: pointer;
}

.cfg-rate-wrap {
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: 100%;
}

.cfg-rate-presets {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.cfg-inline-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.cfg-inline-note {
  font-size: 12px;
  color: var(--text-secondary, #64748b);
  white-space: nowrap;
}

@media (max-width: 1280px) {
  .lf-kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
