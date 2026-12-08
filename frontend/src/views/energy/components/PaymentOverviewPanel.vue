<template>
  <div class="pay-overview-wrap" v-loading="loading">
    <!-- 顶部双汇总卡：本月缴费情况 + 全部已生成通知单总缴费情况 -->
    <div class="overview-grid">
      <!-- 1. 本月缴费情况 -->
      <section class="ov-card">
        <div class="ov-head">
          <div class="ov-title-group">
            <h4 class="ov-title">本月缴费情况</h4>
            <span class="ov-sub">仅统计已生成缴费通知单的账期</span>
          </div>
          <div class="ov-head-actions">
            <el-select
              v-model="selectedMonth"
              size="small"
              style="width: 118px"
              placeholder="选择月份"
              @change="loadOverview(selectedMonth)"
            >
              <el-option v-for="m in availableMonths" :key="m" :label="m" :value="m" />
            </el-select>
            <el-button size="small" plain @click="loadOverview(selectedMonth)">刷新</el-button>
          </div>
        </div>

        <div class="kpi-row">
          <div class="kpi-item">
            <span class="kpi-lb">本月应收</span>
            <strong class="kpi-val">¥{{ money(monthlyTotal.totalDue) }}</strong>
            <span class="kpi-meta">{{ monthlyTotal.noticeCount || 0 }} 张通知单</span>
          </div>
          <div class="kpi-item ok">
            <span class="kpi-lb">本月已收</span>
            <strong class="kpi-val">¥{{ money(monthlyTotal.receivedAmount) }}</strong>
            <span class="kpi-meta">已缴 {{ monthlyTotal.paidCount || 0 }} · 部分 {{ monthlyTotal.partialCount || 0 }}</span>
          </div>
          <div
            class="kpi-item warn kpi-clickable"
            role="button"
            tabindex="0"
            title="点击查看本月未缴费/部分缴费单位明细"
            @click="openUnpaidDialog('monthly', 'ALL')"
            @keydown.enter="openUnpaidDialog('monthly', 'ALL')"
          >
            <span class="kpi-lb">本月未收 <em class="kpi-click-hint">点击查看明细 ›</em></span>
            <strong class="kpi-val">¥{{ money(monthlyTotal.arrearsAmount) }}</strong>
            <span class="kpi-meta">
              未缴 {{ monthlyTotal.unpaidCount || 0 }} 张<template v-if="monthlyTotal.partialCount"> · 部分 {{ monthlyTotal.partialCount }} 张</template>
            </span>
          </div>
        </div>

        <div class="rate-bar">
          <span class="rate-lb">本月收缴率</span>
          <el-progress
            :percentage="Number(monthlyTotal.collectionRate || 0)"
            :stroke-width="10"
            :status="Number(monthlyTotal.collectionRate || 0) >= 99.9 ? 'success' : ''"
            style="flex: 1"
          />
        </div>

        <el-table :data="monthlyBreakdown" size="small" border class="ov-mini-table">
          <el-table-column prop="label" label="费用类型" min-width="96" />
          <el-table-column label="应收" align="right" min-width="92">
            <template #default="{ row }">¥{{ money(row.totalDue) }}</template>
          </el-table-column>
          <el-table-column label="已收" align="right" min-width="92">
            <template #default="{ row }"><span class="txt-ok">¥{{ money(row.receivedAmount) }}</span></template>
          </el-table-column>
          <el-table-column label="未收" align="right" min-width="92">
            <template #default="{ row }">
              <span
                v-if="Number(row.arrearsAmount) > 0"
                class="txt-danger clickable-amt"
                title="点击查看该费用类型本月未缴费明细"
                @click="openUnpaidDialog('monthly', row.key)"
              >¥{{ money(row.arrearsAmount) }}</span>
              <span v-else class="txt-muted">¥{{ money(row.arrearsAmount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="收缴率" align="right" width="72">
            <template #default="{ row }">{{ Number(row.collectionRate || 0).toFixed(1) }}%</template>
          </el-table-column>
        </el-table>
      </section>

      <!-- 2. 总缴费情况（账期内全部已生成缴费通知单累计） -->
      <section class="ov-card">
        <div class="ov-head">
          <div class="ov-title-group">
            <h4 class="ov-title">总缴费情况（账期内累计）</h4>
            <span class="ov-sub">已生成通知单共 {{ overall.periodCount || 0 }} 个账期</span>
          </div>
          <div class="ov-head-actions">
            <el-tag v-if="Number(overall.totalCreditRemaining || 0) > 0" type="success" size="small" effect="plain">
              预收结余池 ¥{{ money(overall.totalCreditRemaining) }}
            </el-tag>
          </div>
        </div>

        <div class="kpi-row">
          <div class="kpi-item">
            <span class="kpi-lb">累计总应收</span>
            <strong class="kpi-val">¥{{ money(overallTotal.totalDue) }}</strong>
            <span class="kpi-meta">{{ overallTotal.noticeCount || 0 }} 张通知单</span>
          </div>
          <div class="kpi-item ok">
            <span class="kpi-lb">累计总已收</span>
            <strong class="kpi-val">¥{{ money(overallTotal.receivedAmount) }}</strong>
            <span class="kpi-meta">已缴 {{ overallTotal.paidCount || 0 }} · 部分 {{ overallTotal.partialCount || 0 }}</span>
          </div>
          <div
            class="kpi-item warn kpi-clickable"
            role="button"
            tabindex="0"
            title="点击查看全部账期未结清单位与通知单明细"
            @click="openUnpaidDialog('overall', 'ALL')"
            @keydown.enter="openUnpaidDialog('overall', 'ALL')"
          >
            <span class="kpi-lb">累计总欠费 <em class="kpi-click-hint">点击查看明细 ›</em></span>
            <strong class="kpi-val">¥{{ money(overallTotal.arrearsAmount) }}</strong>
            <span class="kpi-meta">待结清 {{ arrearsByTenant.length }} 项（{{ overallUnpaidNotices.length }} 张）</span>
          </div>
        </div>

        <div class="rate-bar">
          <span class="rate-lb">综合收缴率</span>
          <el-progress
            :percentage="Number(overallTotal.collectionRate || 0)"
            :stroke-width="10"
            :status="Number(overallTotal.collectionRate || 0) >= 99.9 ? 'success' : ''"
            style="flex: 1"
          />
        </div>

        <el-table :data="overallBreakdown" size="small" border class="ov-mini-table">
          <el-table-column prop="label" label="费用类型" min-width="96" />
          <el-table-column label="累计应收" align="right" min-width="92">
            <template #default="{ row }">¥{{ money(row.totalDue) }}</template>
          </el-table-column>
          <el-table-column label="累计已收" align="right" min-width="92">
            <template #default="{ row }"><span class="txt-ok">¥{{ money(row.receivedAmount) }}</span></template>
          </el-table-column>
          <el-table-column label="累计欠费" align="right" min-width="92">
            <template #default="{ row }">
              <span
                v-if="Number(row.arrearsAmount) > 0"
                class="txt-danger clickable-amt"
                title="点击查看该费用类型累计未缴费明细"
                @click="openUnpaidDialog('overall', row.key)"
              >¥{{ money(row.arrearsAmount) }}</span>
              <span v-else class="txt-muted">¥{{ money(row.arrearsAmount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="收缴率" align="right" width="72">
            <template #default="{ row }">{{ Number(row.collectionRate || 0).toFixed(1) }}%</template>
          </el-table-column>
        </el-table>
      </section>
    </div>

    <!-- 底部明细：欠费单位汇总（支持一笔超额回执跨月顺延） & 预收结余池 -->
    <section class="ov-card detail-tabs-card">
      <el-tabs v-model="activeTab">
        <el-tab-pane :label="`跨月欠费单位汇总（${arrearsByTenant.length}）`" name="arrears">
          <div class="filter-bar">
            <el-radio-group v-model="catFilter" size="small">
              <el-radio-button value="ALL">全部费种</el-radio-button>
              <el-radio-button value="UTILITY">水电及垃圾费</el-radio-button>
              <el-radio-button value="RENT">租金</el-radio-button>
              <el-radio-button value="PROPERTY">物业管理费</el-radio-button>
            </el-radio-group>
            <el-input
              v-model.trim="keyword"
              size="small"
              clearable
              placeholder="搜索租户/公司名称"
              style="width: 220px"
            />
            <span class="bar-tip">支持对多月欠费租户一次性录入/上传大额回执，超额部分自动顺延抵扣后续月份或转入预收结余池</span>
          </div>

          <el-table :data="filteredArrears" size="small" border stripe max-height="360">
            <el-table-column prop="tenantName" label="租户/公司名称" min-width="180" show-overflow-tooltip />
            <el-table-column label="费用类别" width="106" align="center">
              <template #default="{ row }">
                <el-tag :type="catTagType(row.feeCategory)" size="small" effect="plain">{{ row.categoryLabel }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="欠费账期（点击进入该月）" min-width="200">
              <template #default="{ row }">
                <div class="period-tags">
                  <el-tag
                    v-for="n in row.notices"
                    :key="n.id"
                    size="small"
                    :type="Number(n.paymentStatus) === 2 ? 'warning' : 'danger'"
                    effect="plain"
                    class="clickable-tag"
                    :title="`${n.period} 应收¥${money(n.totalDue)} / 欠¥${money(n.arrearsAmount)}`"
                    @click="jumpToNoticeMonth(row.mode, n.period)"
                  >
                    {{ n.period }}（欠¥{{ money(n.arrearsAmount) }}）
                  </el-tag>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="累计应收" width="108" align="right">
              <template #default="{ row }">¥{{ money(row.totalDue) }}</template>
            </el-table-column>
            <el-table-column label="已收" width="102" align="right">
              <template #default="{ row }">¥{{ money(row.receivedAmount) }}</template>
            </el-table-column>
            <el-table-column label="累计欠费" width="115" align="right">
              <template #default="{ row }"><strong class="txt-danger">¥{{ money(row.arrearsAmount) }}</strong></template>
            </el-table-column>
            <el-table-column label="预收结余" width="100" align="right">
              <template #default="{ row }">
                <span v-if="Number(row.availableCredit) > 0" class="txt-ok">¥{{ money(row.availableCredit) }}</span>
                <span v-else class="txt-muted">-</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="150" fixed="right" align="center">
              <template #default="{ row }">
                <el-button type="primary" link size="small" @click="openCarryoverDialog(row)">
                  跨月收款 / 传回执
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <div v-if="!filteredArrears.length" class="empty-note">当前已生成通知单的账期均已结清，暂无欠费单位。</div>
        </el-tab-pane>

        <el-tab-pane :label="`预收结余池（${credits.length}）`" name="credits">
          <div class="bar-tip" style="margin-bottom: 10px">
            当租户单笔回执冲清全部已出账月份后仍有超出金额时，结余连同原回执自动保存在此处；待下月生成新缴费通知单时会自动抵扣（也可在此手动点击「立即抵扣」）。
          </div>
          <el-table :data="credits" size="small" border stripe max-height="340">
            <el-table-column prop="tenantName" label="租户/公司名称" min-width="170" show-overflow-tooltip />
            <el-table-column label="费用类别" width="106" align="center">
              <template #default="{ row }">
                <el-tag :type="catTagType(row.feeCategory)" size="small" effect="plain">{{ row.categoryLabel }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="sourcePeriod" label="来源账期" width="95" align="center" />
            <el-table-column label="原回执总额" width="110" align="right">
              <template #default="{ row }">¥{{ money(row.originalReceiptAmount) }}</template>
            </el-table-column>
            <el-table-column label="剩余可用结余" width="118" align="right">
              <template #default="{ row }"><strong class="txt-ok">¥{{ money(row.remainingAmount) }}</strong></template>
            </el-table-column>
            <el-table-column label="状态与说明" min-width="210" show-overflow-tooltip>
              <template #default="{ row }">
                <div>
                  <el-tag v-if="row.canOffsetNow" type="warning" size="small" effect="plain">
                    当前有待抵扣欠费 ¥{{ money(row.matchingArrears) }}
                  </el-tag>
                  <el-tag v-else type="info" size="small" effect="plain">等待下月出账自动抵扣</el-tag>
                </div>
                <div class="credit-remark">{{ row.remark }}</div>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="175" fixed="right" align="center">
              <template #default="{ row }">
                <el-button
                  v-if="row.canOffsetNow"
                  type="success"
                  link
                  size="small"
                  :loading="applyingCreditId === row.id"
                  @click="applyCreditNow(row)"
                >立即抵扣</el-button>
                <el-button
                  v-if="row.sourceFileId"
                  type="primary"
                  link
                  size="small"
                  @click="previewCreditFile(row)"
                >看回执</el-button>
                <el-popconfirm title="确认作废该笔预收结余？" @confirm="voidCreditRow(row)">
                  <template #reference>
                    <el-button type="danger" link size="small">作废</el-button>
                  </template>
                </el-popconfirm>
              </template>
            </el-table-column>
          </el-table>
          <div v-if="!credits.length" class="empty-note">暂无可用预收结余。</div>
        </el-tab-pane>
      </el-tabs>
    </section>

    <!-- 跨月合并收款 & 自动顺延确认弹窗 -->
    <el-dialog
      v-model="coDialog.visible"
      title="跨月合并收款 / 超额自动顺延核销"
      width="720px"
      destroy-on-close
      append-to-body
    >
      <template v-if="coDialog.group">
        <el-descriptions :column="2" border size="small" style="margin-bottom: 14px">
          <el-descriptions-item label="租户/公司">{{ coDialog.group.tenantName }}</el-descriptions-item>
          <el-descriptions-item label="费用类别">
            <el-tag :type="catTagType(coDialog.group.feeCategory)" size="small">{{ coDialog.group.categoryLabel }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="未结清账期">
            {{ coDialog.group.periods.join('、') }}（共 {{ coDialog.group.unpaidMonthCount }} 个月）
          </el-descriptions-item>
          <el-descriptions-item label="累计欠费合计">
            <strong class="txt-danger">¥{{ money(coDialog.group.arrearsAmount) }}</strong>
          </el-descriptions-item>
        </el-descriptions>

        <el-form label-width="110px" size="small">
          <el-form-item label="起始冲抵账期">
            <el-select v-model="coDialog.startNoticeId" style="width: 100%" @change="refreshPreview">
              <el-option
                v-for="n in coDialog.group.notices"
                :key="n.id"
                :label="`${n.period} · ${n.noticeNo || '通知单'}（应收 ¥${money(n.totalDue)}，尚欠 ¥${money(n.arrearsAmount)}）`"
                :value="n.id"
              />
            </el-select>
          </el-form-item>

          <el-form-item label="本次回执金额">
            <div class="co-amount-row">
              <el-input-number
                v-model="coDialog.payAmount"
                :min="0.01"
                :precision="2"
                :controls="false"
                placeholder="输入实际到账金额（可大于单月或全部欠费）"
                style="width: 220px"
                @change="refreshPreview"
              />
              <span>元</span>
              <el-button size="small" plain @click="setQuickAmount(firstNoticeArrears)">
                结清首月 ¥{{ money(firstNoticeArrears) }}
              </el-button>
              <el-button size="small" type="primary" plain @click="setQuickAmount(coDialog.group.arrearsAmount)">
                结清全部 ¥{{ money(coDialog.group.arrearsAmount) }}
              </el-button>
            </div>
          </el-form-item>

          <el-form-item label="缴费回执原件">
            <div class="co-file-row">
              <input
                ref="coFileInput"
                type="file"
                accept=".pdf,.jpg,.jpeg,.png,.webp,.bmp,.ofd"
                style="display: none"
                @change="onCoFilePicked"
              />
              <el-button size="small" plain @click="coFileInput?.click()">
                {{ coDialog.file ? '重新选择回执' : '选择回执文件（PDF / 图片）' }}
              </el-button>
              <span v-if="coDialog.file" class="co-file-name">{{ coDialog.file.name }}</span>
              <span v-else class="bar-tip">选填；上传后会自动按月份生成区分名称的回执副本并分别挂载</span>
            </div>
          </el-form-item>
        </el-form>

        <!-- 实时顺延分配预览 -->
        <div v-loading="coDialog.previewLoading" class="preview-box">
          <div class="preview-head">
            <strong>自动顺延分配预览（同费种按账期先后冲抵）</strong>
            <el-tag v-if="coDialog.preview?.willCarryover" type="warning" size="small">将自动跨月顺延</el-tag>
          </div>

          <template v-if="coDialog.preview">
            <el-table :data="coDialog.preview.allocations" size="small" border style="margin-top: 8px">
              <el-table-column prop="period" label="账期" width="84" align="center" />
              <el-table-column label="本期应收" width="96" align="right">
                <template #default="{ row }">¥{{ money(row.totalDue) }}</template>
              </el-table-column>
              <el-table-column label="本次核销" width="98" align="right">
                <template #default="{ row }"><strong class="txt-ok">+¥{{ money(row.applyAmount) }}</strong></template>
              </el-table-column>
              <el-table-column label="核销后状态" width="94" align="center">
                <template #default="{ row }">
                  <el-tag :type="row.afterStatus === 1 ? 'success' : 'warning'" size="small">{{ row.afterStatusLabel }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="receiptDisplayName" label="挂载回执名称（体现区别）" min-width="210" show-overflow-tooltip />
            </el-table>

            <el-alert
              v-if="Number(coDialog.preview.excessToCredit || 0) > 0"
              type="success"
              :closable="false"
              show-icon
              style="margin-top: 10px"
              :title="`当前已出账账单全部结清后，超出部分 ¥${money(coDialog.preview.excessToCredit)} 将连同回执自动存入「预收结余池」，下月生成新通知单时自动抵扣！`"
            />
          </template>
          <div v-else class="bar-tip" style="margin-top: 6px">输入收款金额后将自动计算逐月顺延方案。</div>
        </div>
      </template>

      <template #footer>
        <el-button :disabled="coDialog.submitting" @click="coDialog.visible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="coDialog.submitting"
          :disabled="!coDialog.preview || !(Number(coDialog.payAmount) > 0)"
          @click="submitCarryover"
        >确认核销并挂载回执</el-button>
      </template>
    </el-dialog>

    <!-- 未缴费 / 欠费单位具体明细弹窗（点击本月未收 / 累计总欠费打开） -->
    <el-dialog
      v-model="unpaidDialog.visible"
      :title="unpaidDialog.scope === 'monthly' ? `${selectedMonth || '本月'} 未缴费通知单明细` : '账期内累计未缴费单位明细'"
      width="980px"
      top="5vh"
      destroy-on-close
      append-to-body
    >
      <div class="filter-bar" style="margin-bottom: 10px">
        <el-radio-group v-model="unpaidDialog.scope" size="small">
          <el-radio-button value="monthly">本月（{{ selectedMonth || '当前' }}）</el-radio-button>
          <el-radio-button value="overall">全部已出账期累计</el-radio-button>
        </el-radio-group>
        <el-radio-group v-model="unpaidDialog.category" size="small">
          <el-radio-button value="ALL">全部费种</el-radio-button>
          <el-radio-button value="UTILITY">水电及垃圾费</el-radio-button>
          <el-radio-button value="RENT">租金</el-radio-button>
          <el-radio-button value="PROPERTY">物业管理费</el-radio-button>
        </el-radio-group>
        <el-input
          v-model.trim="unpaidDialog.keyword"
          size="small"
          clearable
          placeholder="搜索租户/公司、单元或单号"
          style="width: 210px"
        />
        <span class="unpaid-summary-pill">
          共 <strong>{{ filteredUnpaidNotices.length }}</strong> 张未结清 · 未缴合计
          <strong class="txt-danger">¥{{ money(filteredUnpaidTotal) }}</strong>
        </span>
      </div>

      <el-table :data="filteredUnpaidNotices" size="small" border stripe max-height="460">
        <el-table-column prop="period" label="账期" width="84" align="center" />
        <el-table-column prop="tenantName" label="租户/公司名称" min-width="180" show-overflow-tooltip />
        <el-table-column label="费用类别" width="102" align="center">
          <template #default="{ row }">
            <el-tag :type="catTagType(row.feeCategory)" size="small" effect="plain">{{ row.categoryLabel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="unitName" label="厂房/区域" min-width="115" show-overflow-tooltip />
        <el-table-column prop="noticeNo" label="通知单号" width="165" show-overflow-tooltip />
        <el-table-column label="状态" width="86" align="center">
          <template #default="{ row }">
            <el-tag :type="Number(row.paymentStatus) === 2 ? 'warning' : 'danger'" size="small" effect="plain">
              {{ row.paymentStatusLabel || (Number(row.paymentStatus) === 2 ? '部分缴费' : '未缴费') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="应收" width="100" align="right">
          <template #default="{ row }">¥{{ money(row.totalDue) }}</template>
        </el-table-column>
        <el-table-column label="已收" width="96" align="right">
          <template #default="{ row }">¥{{ money(row.receivedAmount) }}</template>
        </el-table-column>
        <el-table-column label="未缴欠费" width="108" align="right">
          <template #default="{ row }"><strong class="txt-danger">¥{{ money(row.arrearsAmount) }}</strong></template>
        </el-table-column>
        <el-table-column label="操作" width="142" fixed="right" align="center">
          <template #default="{ row }">
            <el-button type="primary" link size="small" @click="jumpFromUnpaid(row)">进入该月</el-button>
            <el-button type="success" link size="small" @click="payFromUnpaid(row)">收款/传回执</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div v-if="!filteredUnpaidNotices.length" class="empty-note">当前筛选条件下已全部结清，暂无未缴费通知单。</div>

      <template #footer>
        <el-button @click="unpaidDialog.visible = false">关闭</el-button>
      </template>
    </el-dialog>

    <FilePreviewDialog v-model="previewState.visible" :file="previewState.file" />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { paymentSummaryApi } from '@/api/energy'
import FilePreviewDialog from './FilePreviewDialog.vue'

const emit = defineEmits(['open-month', 'changed'])

const loading = ref(false)
const selectedMonth = ref('')
const availableMonths = ref([])
const monthly = ref({ total: {}, breakdown: [] })
const overall = ref({ total: {}, breakdown: [], periodCount: 0, totalCreditRemaining: 0 })
const arrearsByTenant = ref([])
const credits = ref([])
const monthlyUnpaidNotices = ref([])
const overallUnpaidNotices = ref([])
const unpaidDialog = reactive({
  visible: false,
  scope: 'monthly',
  category: 'ALL',
  keyword: ''
})

const activeTab = ref('arrears')
const catFilter = ref('ALL')
const keyword = ref('')
const applyingCreditId = ref(null)
const previewState = reactive({ visible: false, file: null })

const monthlyTotal = computed(() => monthly.value?.total || {})
const monthlyBreakdown = computed(() => monthly.value?.breakdown || [])
const overallTotal = computed(() => overall.value?.total || {})
const overallBreakdown = computed(() => overall.value?.breakdown || [])

const filteredArrears = computed(() => {
  const kw = keyword.value.toLowerCase()
  return (arrearsByTenant.value || []).filter((item) => {
    if (catFilter.value !== 'ALL' && item.feeCategory !== catFilter.value) return false
    if (kw && !String(item.tenantName || '').toLowerCase().includes(kw)) return false
    return true
  })
})

const filteredUnpaidNotices = computed(() => {
  const base = unpaidDialog.scope === 'monthly' ? (monthlyUnpaidNotices.value || []) : (overallUnpaidNotices.value || [])
  const kw = unpaidDialog.keyword.toLowerCase()
  return base.filter((row) => {
    if (unpaidDialog.category !== 'ALL' && row.feeCategory !== unpaidDialog.category) return false
    if (kw) {
      const hay = `${row.tenantName || ''} ${row.unitName || ''} ${row.noticeNo || ''}`.toLowerCase()
      if (!hay.includes(kw)) return false
    }
    return true
  })
})

const filteredUnpaidTotal = computed(() =>
  filteredUnpaidNotices.value.reduce((s, r) => s + Number(r.arrearsAmount || 0), 0)
)

function openUnpaidDialog(scope = 'monthly', category = 'ALL') {
  unpaidDialog.scope = scope === 'overall' ? 'overall' : 'monthly'
  unpaidDialog.category = category || 'ALL'
  unpaidDialog.keyword = ''
  unpaidDialog.visible = true
}

function jumpFromUnpaid(row) {
  unpaidDialog.visible = false
  jumpToNoticeMonth(row.mode, row.period)
}

function payFromUnpaid(row) {
  const group = (arrearsByTenant.value || []).find(
    (g) => g.mode === row.mode && g.feeCategory === row.feeCategory && g.tenantName === row.tenantName
  )
  unpaidDialog.visible = false
  if (group) {
    openCarryoverDialog(group)
    coDialog.startNoticeId = row.id
    refreshPreview()
    return
  }
  jumpToNoticeMonth(row.mode, row.period)
}

const coFileInput = ref(null)
const coDialog = reactive({
  visible: false,
  group: null,
  startNoticeId: null,
  payAmount: null,
  file: null,
  preview: null,
  previewLoading: false,
  submitting: false
})

const firstNoticeArrears = computed(() => {
  const notices = coDialog.group?.notices || []
  const hit = notices.find((n) => n.id === coDialog.startNoticeId) || notices[0]
  return Number(hit?.arrearsAmount || 0)
})

async function loadOverview(month) {
  loading.value = true
  try {
    const data = await paymentSummaryApi.overview(month)
    selectedMonth.value = data?.selectedMonth || ''
    availableMonths.value = data?.availableMonths || []
    monthly.value = data?.monthly || { total: {}, breakdown: [] }
    overall.value = data?.overall || { total: {}, breakdown: [], periodCount: 0, totalCreditRemaining: 0 }
    arrearsByTenant.value = data?.arrearsByTenant || []
    credits.value = data?.credits || []
    monthlyUnpaidNotices.value = data?.monthlyUnpaidNotices || []
    overallUnpaidNotices.value = data?.overallUnpaidNotices || []
  } catch (e) {
    ElMessage.error(e?.message || '缴费情况汇总加载失败')
  } finally {
    loading.value = false
  }
}

function openCarryoverDialog(group) {
  coDialog.group = group
  coDialog.startNoticeId = group.earliestNoticeId
  coDialog.payAmount = Number(group.arrearsAmount || 0)
  coDialog.file = null
  coDialog.preview = null
  coDialog.visible = true
  refreshPreview()
}

function setQuickAmount(val) {
  coDialog.payAmount = Math.round(Number(val || 0) * 100) / 100
  refreshPreview()
}

function onCoFilePicked(ev) {
  const f = ev?.target?.files?.[0]
  if (f) {
    coDialog.file = f
    refreshPreview()
  }
}

async function refreshPreview() {
  if (!coDialog.group || !coDialog.startNoticeId || !(Number(coDialog.payAmount) > 0)) {
    coDialog.preview = null
    return
  }
  coDialog.previewLoading = true
  try {
    coDialog.preview = await paymentSummaryApi.previewCarryover({
      mode: coDialog.group.mode,
      noticeId: coDialog.startNoticeId,
      payAmount: Number(coDialog.payAmount),
      fileName: coDialog.file?.name || 'receipt.pdf'
    })
  } catch (e) {
    coDialog.preview = null
    ElMessage.error(e?.message || '分配预览计算失败')
  } finally {
    coDialog.previewLoading = false
  }
}

async function submitCarryover() {
  if (!coDialog.group || !coDialog.startNoticeId || !(Number(coDialog.payAmount) > 0)) return
  coDialog.submitting = true
  try {
    const fd = new FormData()
    fd.append('mode', coDialog.group.mode)
    fd.append('noticeId', String(coDialog.startNoticeId))
    fd.append('payAmount', String(coDialog.payAmount))
    if (coDialog.file) fd.append('file', coDialog.file)
    const res = await paymentSummaryApi.executeCarryover(fd)
    ElMessage.success(res?.summaryText || '跨月核销完成')
    coDialog.visible = false
    await loadOverview(selectedMonth.value)
    emit('changed')
  } catch (e) {
    ElMessage.error(e?.message || '跨月核销失败')
  } finally {
    coDialog.submitting = false
  }
}

async function applyCreditNow(row) {
  applyingCreditId.value = row.id
  try {
    const res = await paymentSummaryApi.applyCredit(row.id)
    ElMessage.success(res?.summaryText || '预收结余已抵扣')
    await loadOverview(selectedMonth.value)
    emit('changed')
  } catch (e) {
    ElMessage.error(e?.message || '抵扣失败')
  } finally {
    applyingCreditId.value = null
  }
}

async function voidCreditRow(row) {
  try {
    await paymentSummaryApi.voidCredit(row.id)
    ElMessage.success('已作废该笔预收结余')
    await loadOverview(selectedMonth.value)
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  }
}

function previewCreditFile(row) {
  previewState.file = { id: row.sourceFileId, originalName: row.sourceFileName || '原回执' }
  previewState.visible = true
}

function jumpToNoticeMonth(mode, period) {
  emit('open-month', { mode, period })
}

function catTagType(cat) {
  if (cat === 'RENT') return 'primary'
  if (cat === 'PROPERTY') return 'success'
  return 'warning'
}

function money(v) {
  const n = Number(v)
  if (!Number.isFinite(n)) return '0.00'
  return n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

defineExpose({ reload: () => loadOverview(selectedMonth.value) })
onMounted(() => loadOverview())
</script>

<style scoped>
.pay-overview-wrap {
  margin-top: 16px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.overview-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

@media (max-width: 1080px) {
  .overview-grid {
    grid-template-columns: 1fr;
  }
}

.ov-card {
  background: rgba(255, 255, 255, 0.92);
  border: 1px solid rgba(226, 232, 240, 0.95);
  border-radius: 14px;
  padding: 16px 18px;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
}

.ov-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.ov-title-group {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
}

.ov-title {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: #0f172a;
}

.ov-sub {
  font-size: 12px;
  color: #64748b;
}

.ov-head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.kpi-row {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 12px;
}

.kpi-item {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.kpi-item.ok {
  background: #f0fdf4;
  border-color: #bbf7d0;
}

.kpi-item.warn {
  background: #fef2f2;
  border-color: #fecaca;
}

.kpi-clickable {
  cursor: pointer;
  transition: transform 0.15s ease, box-shadow 0.15s ease, border-color 0.15s ease;
}

.kpi-clickable:hover {
  transform: translateY(-1px);
  border-color: #f87171;
  box-shadow: 0 4px 12px rgba(220, 38, 38, 0.12);
}

.kpi-click-hint {
  font-style: normal;
  font-size: 11px;
  color: #dc2626;
  margin-left: 4px;
  opacity: 0.85;
}

.clickable-amt {
  cursor: pointer;
  text-decoration: underline dotted;
}

.clickable-amt:hover {
  opacity: 0.8;
}

.unpaid-summary-pill {
  margin-left: auto;
  font-size: 12.5px;
  color: #334155;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  padding: 4px 10px;
  border-radius: 999px;
}

.kpi-lb {
  font-size: 11.5px;
  color: #64748b;
}

.kpi-val {
  font-size: 17px;
  font-weight: 700;
  color: #0f172a;
}

.kpi-item.ok .kpi-val {
  color: #15803d;
}

.kpi-item.warn .kpi-val {
  color: #dc2626;
}

.kpi-meta {
  font-size: 11px;
  color: #64748b;
}

.rate-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.rate-lb {
  font-size: 12px;
  color: #475569;
  font-weight: 600;
  white-space: nowrap;
}

.ov-mini-table {
  width: 100%;
}

.txt-ok {
  color: #15803d;
  font-weight: 600;
}

.txt-danger {
  color: #dc2626;
}

.txt-muted {
  color: #94a3b8;
}

.detail-tabs-card {
  padding-top: 10px;
}

.filter-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.bar-tip {
  font-size: 12px;
  color: #64748b;
}

.period-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.clickable-tag {
  cursor: pointer;
}

.clickable-tag:hover {
  opacity: 0.85;
}

.credit-remark {
  font-size: 11.5px;
  color: #64748b;
  margin-top: 3px;
}

.empty-note {
  text-align: center;
  padding: 20px 0;
  font-size: 13px;
  color: #94a3b8;
}

.co-amount-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.co-file-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.co-file-name {
  font-size: 12.5px;
  color: #15803d;
  font-weight: 600;
}

.preview-box {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 12px;
}

.preview-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  color: #0f172a;
}
</style>
