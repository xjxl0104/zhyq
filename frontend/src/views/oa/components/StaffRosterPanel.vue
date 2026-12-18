<template>
  <div class="roster-panel">
    <!-- 顶部月份切换与视图控制栏 -->
    <div class="rp-bar">
      <div class="rp-left">
        <el-button-group size="small">
          <el-button @click="shiftMonth(-1)">上一月</el-button>
          <el-button :type="month === currentMonthStr ? 'primary' : 'default'" @click="month = currentMonthStr">本月</el-button>
          <el-button @click="shiftMonth(1)">下一月</el-button>
        </el-button-group>
        <el-date-picker
          v-model="month"
          type="month"
          size="small"
          value-format="YYYY-MM"
          :clearable="false"
          style="width: 132px"
        />
        <el-radio-group v-model="subView" size="small">
          <el-radio-button value="matrix">月度排班表</el-radio-button>
          <el-radio-button value="analytics">排班可视化分析</el-radio-button>
        </el-radio-group>
        <el-select v-model="filter.unitName" placeholder="全部单位" clearable filterable size="small" style="width: 145px" @change="loadMonthly">
          <el-option v-for="u in unitOptions" :key="u" :label="u" :value="u" />
        </el-select>
        <el-input
          v-model="filter.keyword"
          placeholder="搜索姓名 / 岗位 / 手机"
          clearable
          size="small"
          style="width: 165px"
          @keyup.enter="loadMonthly"
          @clear="loadMonthly"
        />
      </div>
      <div class="rp-right">
        <el-button size="small" type="primary" @click="uploadDlg.visible = true">上传排班表</el-button>
        <el-button size="small" type="success" plain @click="openMemberDialog">+ 增减排班人员</el-button>
        <el-button size="small" plain @click="openShiftConfigDialog">班次时间设置</el-button>
        <el-button size="small" plain type="primary" @click="openBatchDialog">批量排班</el-button>
        <el-button size="small" @click="copyPrevMonth">复制上月</el-button>
        <el-button size="small" @click="downloadExcel(true)">下载模板</el-button>
        <el-button size="small" @click="downloadExcel(false)">导出当月Excel</el-button>
      </div>
    </div>

    <!-- 已有排班月份快捷切换条 -->
    <div v-if="availableMonths.length > 1" class="month-pills">
      <span class="mp-label">快捷切换月份：</span>
      <el-check-tag
        v-for="m in availableMonths"
        :key="m"
        :checked="month === m"
        @change="month = m"
      >{{ m }}</el-check-tag>
    </div>

    <!-- KPI 概览卡片 -->
    <div class="kpi-strip">
      <div class="kpi-card"><span>{{ month }} 排班人数</span><strong>{{ analytics.scheduledStaff || 0 }} / {{ analytics.totalStaff || 0 }}</strong></div>
      <div class="kpi-card blue"><span>早班 / 晚班 / 机动</span><strong>{{ analytics.totalMorningShifts || 0 }} <small>/</small> {{ analytics.totalNightShifts || 0 }} <small>/</small> {{ analytics.totalFlexShifts || 0 }}</strong></div>
      <div class="kpi-card ok"><span>人均月出勤天数</span><strong>{{ analytics.avgWorkDays || 0 }} <small>天</small></strong></div>
      <div class="kpi-card"><span>人均月休天数</span><strong>{{ analytics.avgRestDays || 0 }} <small>天</small></strong></div>
      <div class="kpi-card" :class="{ warn: (analytics.maxConsecutiveWorkDays || 0) >= 8 }">
        <span>最长连续上班</span>
        <strong>{{ analytics.maxConsecutiveWorkDays || 0 }} <small>天</small></strong>
      </div>
      <div class="kpi-card" :class="{ warn: (analytics.totalLeaveSickShifts || 0) > 0 }">
        <span>请假 / 病假人次</span>
        <strong>{{ analytics.totalLeaveSickShifts || 0 }}</strong>
      </div>
    </div>

    <!-- ==================== 视图一：月度排班矩阵（参考花都椰林排班表格式） ==================== -->
    <template v-if="subView === 'matrix'">
      <!-- 快捷拖拽上传提示条 + 班次工作时间展示 -->
      <div
        class="quick-drop-bar"
        :class="{ 'is-over': dropActive }"
        @dragover.prevent="dropActive = true"
        @dragleave="dropActive = false"
        @drop.prevent="onQuickDrop"
      >
        <div class="qdb-left">
          <span class="shift-time-pill"><span class="shift-chip sc-MORNING">早</span> 早班 {{ shiftTimeRange('MORNING') }}</span>
          <span class="shift-time-pill"><span class="shift-chip sc-NIGHT">晚</span> 晚班 {{ shiftTimeRange('NIGHT') }}</span>
          <span class="shift-time-pill"><span class="shift-chip sc-FLEX">机</span> 机动班 {{ shiftTimeRange('FLEX') }}</span>
          <span class="shift-chip sc-REST">休</span>
          <span class="shift-chip sc-SICK">病</span>
          <span class="shift-chip sc-LEAVE">假</span>
          <span class="shift-chip sc-ONBOARD">入</span>
          <span class="shift-chip sc-RESIGNED">离</span>
          <span class="qdb-hint">点格切班 · 点姓名旁「移出」可调整本月人员（次月默认取员工信息表在职人员）</span>
        </div>
        <div class="qdb-right">
          <el-button v-if="hasCustomMembers" link type="warning" size="small" @click="resetMembers">恢复默认员工名单</el-button>
          <el-button link type="primary" size="small" @click="openShiftConfigDialog">设置工作时间</el-button>
          <el-button link type="primary" size="small" @click="uploadDlg.visible = true">上传文件</el-button>
        </div>
      </div>

      <div class="matrix-card" v-loading="loading">
        <div class="matrix-scroll">
          <table class="roster-table">
            <thead>
              <tr>
                <th class="st-col col-seq" rowspan="2">编号</th>
                <th class="st-col col-name" rowspan="2">姓名</th>
                <th class="st-col col-pos" rowspan="2">岗位</th>
                <th class="st-col col-phone" rowspan="2">联系方式</th>
                <th
                  v-for="d in days"
                  :key="'d-' + d.day"
                  class="day-th"
                  :class="{ weekend: d.isWeekend, today: d.isToday }"
                >{{ d.day }}</th>
                <th class="sum-th" rowspan="2">早班</th>
                <th class="sum-th" rowspan="2">晚班</th>
                <th class="sum-th" rowspan="2">机动</th>
                <th class="sum-th" rowspan="2">休</th>
                <th class="sum-th" rowspan="2">假/病</th>
                <th class="sum-th sum-work" rowspan="2">出勤</th>
              </tr>
              <tr>
                <th
                  v-for="d in days"
                  :key="'w-' + d.day"
                  class="dow-th"
                  :class="{ weekend: d.isWeekend, today: d.isToday }"
                >{{ d.dow.replace('周', '') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(row, idx) in rows" :key="row.staffId" class="staff-row">
                <td class="st-col col-seq center">{{ idx + 1 }}</td>
                <td class="st-col col-name">
                  <div class="nm-line">
                    <strong>{{ row.name }}</strong>
                    <el-tooltip v-if="row.maxConsecutiveWorkDays >= 8" :content="`本月最长连续上班 ${row.maxConsecutiveWorkDays} 天`" placement="top">
                      <span class="streak-dot">{{ row.maxConsecutiveWorkDays }}连</span>
                    </el-tooltip>
                    <button
                      type="button"
                      class="rm-member-btn"
                      title="移出本月排班表（不影响员工信息表及下月默认名单）"
                      @click.stop="removeMemberFromMonth(row)"
                    >×</button>
                  </div>
                </td>
                <td class="st-col col-pos">{{ row.position || '-' }}</td>
                <td class="st-col col-phone muted">{{ row.phone || '-' }}</td>
                <td
                  v-for="d in days"
                  :key="row.staffId + '-' + d.day"
                  class="day-td"
                  :class="{ weekend: d.isWeekend, today: d.isToday }"
                  @click="openCellPicker(row, d)"
                >
                  <span
                    v-if="row.days && row.days[String(d.day)]"
                    class="cell-badge"
                    :class="`sc-${row.days[String(d.day)].shiftCode}`"
                    :title="cellTooltip(row, d, row.days[String(d.day)])"
                  >{{ row.days[String(d.day)].shortLabel }}</span>
                  <span v-else class="cell-empty">·</span>
                </td>
                <td class="sum-td blue-txt">{{ row.morningDays }}</td>
                <td class="sum-td purple-txt">{{ row.nightDays }}</td>
                <td class="sum-td teal-txt">{{ row.flexDays || 0 }}</td>
                <td class="sum-td green-txt">{{ row.restDays }}</td>
                <td class="sum-td amber-txt">{{ (row.sickDays || 0) + (row.leaveDays || 0) }}</td>
                <td class="sum-td sum-work"><strong>{{ row.workDays }}</strong></td>
              </tr>
              <tr v-if="!loading && !rows.length">
                <td :colspan="days.length + 10" class="empty-td">
                  {{ month }} 暂无排班数据；请点击「+ 增减排班人员」或「上传排班表」导入 Excel/CSV。
                </td>
              </tr>
            </tbody>
            <tfoot v-if="rows.length">
              <tr class="foot-row">
                <td class="st-col foot-label" colspan="4">每日早班人数</td>
                <td v-for="d in days" :key="'fm-' + d.day" class="foot-td blue-txt">{{ d.morningCount }}</td>
                <td class="foot-td" colspan="6">{{ analytics.totalMorningShifts }}</td>
              </tr>
              <tr class="foot-row">
                <td class="st-col foot-label" colspan="4">每日晚班人数</td>
                <td v-for="d in days" :key="'fn-' + d.day" class="foot-td purple-txt" :class="{ zero: analytics.totalNightShifts > 0 && d.workCount > 0 && d.nightCount === 0 }">{{ d.nightCount }}</td>
                <td class="foot-td" colspan="6">{{ analytics.totalNightShifts }}</td>
              </tr>
              <tr v-if="(analytics.totalFlexShifts || 0) > 0" class="foot-row">
                <td class="st-col foot-label" colspan="4">每日机动班人数</td>
                <td v-for="d in days" :key="'ff-' + d.day" class="foot-td teal-txt">{{ d.flexCount || 0 }}</td>
                <td class="foot-td" colspan="6">{{ analytics.totalFlexShifts }}</td>
              </tr>
              <tr class="foot-row">
                <td class="st-col foot-label" colspan="4">每日休息人数</td>
                <td v-for="d in days" :key="'fr-' + d.day" class="foot-td green-txt">{{ d.restCount }}</td>
                <td class="foot-td" colspan="6">{{ analytics.totalRestShifts }}</td>
              </tr>
              <tr class="foot-row foot-total">
                <td class="st-col foot-label" colspan="4">每日在岗合计</td>
                <td v-for="d in days" :key="'fw-' + d.day" class="foot-td"><strong>{{ d.workCount }}</strong></td>
                <td class="foot-td" colspan="6"><strong>{{ analytics.totalWorkShifts }}</strong></td>
              </tr>
            </tfoot>
          </table>
        </div>
      </div>
    </template>

    <!-- ==================== 视图二：排班可视化分析 ==================== -->
    <template v-else>
      <div v-if="(analytics.alerts || []).length" class="alerts-box">
        <div class="ab-title">排班健康度与风险提醒（{{ analytics.alerts.length }} 条）</div>
        <div class="ab-list">
          <el-alert
            v-for="(a, i) in analytics.alerts"
            :key="i"
            :type="a.level === 'danger' ? 'error' : 'warning'"
            :title="`【${a.type}】${a.message}`"
            :closable="false"
            show-icon
          />
        </div>
      </div>

      <div class="charts-grid" v-loading="loading">
        <div class="chart-card span-2">
          <div class="cc-head">
            <strong>{{ month }} 员工班次构成对比（早班 / 晚班 / 休息 / 请假病假）</strong>
            <span class="muted">快速识别晚班倾斜与休息偏少人员</span>
          </div>
          <div ref="staffChartRef" class="chart-box" />
        </div>

        <div class="chart-card span-2">
          <div class="cc-head">
            <strong>{{ month }} 每日在岗兵力走势（1日 ~ {{ days.length }}日）</strong>
            <span class="muted">监控每日早/晚班在岗人数，提前发现兵力薄弱日期</span>
          </div>
          <div ref="dailyChartRef" class="chart-box" />
        </div>

        <div class="chart-card">
          <div class="cc-head">
            <strong>全员班次结构占比</strong>
          </div>
          <div ref="pieChartRef" class="chart-box" />
        </div>

        <div class="chart-card">
          <div class="cc-head">
            <strong>分岗位出勤工日分布</strong>
          </div>
          <div ref="posChartRef" class="chart-box" />
        </div>
      </div>
    </template>

    <!-- ==================== 弹窗：单格一键切班 ==================== -->
    <el-dialog v-model="cellDlg.visible" :title="`设置班次 · ${cellDlg.staffName}（${cellDlg.date}）`" width="460px" append-to-body destroy-on-close>
      <div class="quick-shift-grid">
        <button
          v-for="p in shiftPresets"
          :key="p.code"
          type="button"
          class="qs-btn"
          :class="[`sc-${p.code}`, { active: cellDlg.shiftCode === p.code }]"
          @click="saveSingleCell(p.code)"
        >
          <span class="qs-short">{{ p.short }}</span>
          <span class="qs-name">{{ p.name }}</span>
          <span v-if="shiftTimeRange(p.code)" class="qs-time">{{ shiftTimeRange(p.code) }}</span>
        </button>
      </div>
      <div class="qs-foot">
        <el-button size="small" type="danger" plain @click="saveSingleCell('CLEAR')">清空当日排班</el-button>
        <el-button size="small" @click="cellDlg.visible = false">关闭</el-button>
      </div>
    </el-dialog>

    <!-- ==================== 弹窗：增减当月排班人员 ==================== -->
    <el-dialog v-model="memberDlg.visible" :title="`增减排班人员 · ${month}`" width="560px" append-to-body destroy-on-close>
      <el-alert
        type="info"
        :closable="false"
        show-icon
        style="margin-bottom: 12px"
        title="本处调整仅针对当前月份排班名单；下个月的排班表默认自动同步「员工信息」表中的全部在职员工。"
      />
      <el-tabs v-model="memberDlg.mode">
        <el-tab-pane label="从员工信息表添加" name="existing">
          <el-form label-width="90px" size="small">
            <el-form-item label="选择员工">
              <el-select v-model="memberDlg.staffId" filterable placeholder="搜索并选择未在当月名单中的员工" style="width: 100%">
                <el-option
                  v-for="st in candidateStaffList"
                  :key="st.id"
                  :label="`${st.name}（${st.position || '-'} · ${st.unitName || '-'} · ${st.workStatus === 'RESIGNED' ? '已离职' : '在职'}）`"
                  :value="st.id"
                />
              </el-select>
            </el-form-item>
          </el-form>
          <div v-if="!candidateStaffList.length" class="muted" style="padding: 8px 0">
            员工信息表中的员工均已在 {{ month }} 排班名单中；可切换到「新建员工并加入」录入新人员。
          </div>
        </el-tab-pane>
        <el-tab-pane label="新建员工并加入" name="new">
          <el-form :model="memberDlg.newStaff" label-width="85px" size="small">
            <el-row :gutter="10">
              <el-col :span="12"><el-form-item label="姓名" required><el-input v-model="memberDlg.newStaff.name" placeholder="员工姓名" /></el-form-item></el-col>
              <el-col :span="12"><el-form-item label="岗位"><el-input v-model="memberDlg.newStaff.position" placeholder="如：保安员 / 保洁员 / 机动员" /></el-form-item></el-col>
              <el-col :span="12"><el-form-item label="联系方式"><el-input v-model="memberDlg.newStaff.phone" placeholder="手机号" /></el-form-item></el-col>
              <el-col :span="12"><el-form-item label="所属单位"><el-input v-model="memberDlg.newStaff.unitName" placeholder="如：花都椰林" /></el-form-item></el-col>
            </el-row>
          </el-form>
        </el-tab-pane>
      </el-tabs>
      <template #footer>
        <el-button v-if="hasCustomMembers" type="warning" plain @click="resetMembers">恢复为员工表默认名单</el-button>
        <el-button @click="memberDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="memberDlg.saving" @click="submitAddMember">确认加入 {{ month }} 排班</el-button>
      </template>
    </el-dialog>

    <!-- ==================== 弹窗：早班 / 晚班 / 机动班工作时间设置 ==================== -->
    <el-dialog v-model="shiftCfgDlg.visible" title="排班班次工作时间设置（早班 / 晚班 / 机动班）" width="600px" append-to-body destroy-on-close>
      <el-alert
        type="info"
        :closable="false"
        show-icon
        style="margin-bottom: 12px"
        title="配置后的工作时间将实时显示在排班表图例、单格切班和排班详情提示中，后续排班将自动套用该时间段。"
      />
      <el-table :data="shiftCfgDlg.list" border size="small">
        <el-table-column label="班次" width="110" align="center">
          <template #default="{ row }">
            <span class="shift-chip" :class="`sc-${row.shiftCode}`">{{ row.shortLabel }}</span>
            <strong style="margin-left: 6px">{{ row.shiftName }}</strong>
          </template>
        </el-table-column>
        <el-table-column label="上班时间" width="135" align="center">
          <template #default="{ row }">
            <el-time-select v-model="row.startTime" start="00:00" step="00:30" end="23:30" placeholder="上班" size="small" style="width: 112px" />
          </template>
        </el-table-column>
        <el-table-column label="下班时间" width="135" align="center">
          <template #default="{ row }">
            <el-time-select v-model="row.endTime" start="00:00" step="00:30" end="23:30" placeholder="下班" size="small" style="width: 112px" />
          </template>
        </el-table-column>
        <el-table-column label="说明">
          <template #default="{ row }">
            <el-input v-model="row.remark" size="small" placeholder="如：两班倒白班 / 机动支援" />
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="shiftCfgDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="shiftCfgDlg.saving" @click="saveShiftConfigs">保存工作时间</el-button>
      </template>
    </el-dialog>

    <!-- ==================== 弹窗：拖拽 / 手动上传排班表 ==================== -->
    <el-dialog v-model="uploadDlg.visible" title="上传月度排班表（支持 Excel / CSV）" width="580px" append-to-body destroy-on-close>
      <el-alert
        type="info"
        :closable="false"
        show-icon
        style="margin-bottom: 12px"
        title="兼容「编号/姓名/岗位/联系方式 + 1~31日 + 早/晚/休/病/假/入/离」排班表，支持单月或多月合并表自动拆分导入，未建档员工将自动同步录入员工信息。"
      />
      <el-form label-width="105px" size="small" style="margin-bottom: 10px">
        <el-row :gutter="10">
          <el-col :span="12">
            <el-form-item label="默认归属月份">
              <el-date-picker v-model="uploadDlg.fallbackMonth" type="month" value-format="YYYY-MM" :clearable="false" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="默认所属单位">
              <el-input v-model="uploadDlg.unitName" placeholder="留空自动识别表头(如花都椰林)" clearable />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <el-upload
        drag
        action="#"
        :auto-upload="false"
        :show-file-list="false"
        accept=".xlsx,.xls,.csv"
        :on-change="onUploadSelect"
        v-loading="uploadDlg.uploading"
      >
        <div class="upload-area">
          <div class="ua-title">将排班表文件拖拽到此处，或点击选择文件</div>
          <div class="ua-sub">支持 .xlsx / .xls / .csv 格式 · 自动识别标题中的年月（如 2026年12月花都椰林排班表）</div>
        </div>
      </el-upload>
      <div v-if="uploadDlg.result" class="upload-res">
        导入成功：共识别 <strong>{{ uploadDlg.result.monthCount }}</strong> 个月份（{{ (uploadDlg.result.importedMonths || []).join('、') }}），
        写入 <strong>{{ uploadDlg.result.shiftCount }}</strong> 条排班记录（匹配已有员工 {{ uploadDlg.result.staffMatched }} 人，自动建档 {{ uploadDlg.result.staffCreated }} 人）。
      </div>
      <template #footer>
        <el-button @click="downloadExcel(true)">下载标准排班模板</el-button>
        <el-button type="primary" @click="uploadDlg.visible = false">完成</el-button>
      </template>
    </el-dialog>

    <!-- ==================== 弹窗：批量排班 ==================== -->
    <el-dialog v-model="batchDlg.visible" title="批量排班" width="520px" append-to-body destroy-on-close>
      <el-form :model="batchDlg.form" label-width="92px" size="small">
        <el-form-item label="选择员工" required>
          <el-select v-model="batchDlg.form.staffIds" multiple filterable placeholder="可多选员工" style="width: 100%">
            <el-option v-for="r in rows" :key="r.staffId" :label="`${r.name}（${r.position || '-'}）`" :value="r.staffId" />
          </el-select>
        </el-form-item>
        <el-form-item label="日期范围" required>
          <el-date-picker
            v-model="batchDlg.dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="班次" required>
          <el-select v-model="batchDlg.form.shiftCode" style="width: 100%">
            <el-option v-for="p in shiftPresets" :key="p.code" :label="`${p.short} - ${p.name}`" :value="p.code" />
            <el-option label="清空所选日期排班" value="CLEAR" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="batchDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="batchDlg.saving" @click="submitBatch">确定批量排班</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as echarts from 'echarts'
import { parkStaffApi } from '@/api/oa'

const props = defineProps({
  unitOptions: { type: Array, default: () => [] }
})
const emit = defineEmits(['staff-updated'])

const now = new Date()
const currentMonthStr = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
const month = ref(currentMonthStr)
const subView = ref('matrix')
const loading = ref(false)
const filter = reactive({ unitName: '', keyword: '' })

const days = ref([])
const rows = ref([])
const availableMonths = ref([currentMonthStr])
const shiftConfigs = ref([])
const hasCustomMembers = ref(false)
const analytics = ref({})

const shiftPresets = [
  { code: 'MORNING', short: '早', name: '早班' },
  { code: 'NIGHT', short: '晚', name: '晚班' },
  { code: 'FLEX', short: '机', name: '机动班' },
  { code: 'REST', short: '休', name: '休息' },
  { code: 'SICK', short: '病', name: '病假' },
  { code: 'LEAVE', short: '假', name: '请假' },
  { code: 'ONBOARD', short: '入', name: '入职' },
  { code: 'RESIGNED', short: '离', name: '离职' },
  { code: 'DAY', short: '白', name: '白班' }
]

const shiftCfgMap = computed(() => {
  const m = {}
  for (const c of shiftConfigs.value || []) {
    if (c?.shiftCode) m[c.shiftCode] = c
  }
  return m
})

function shiftTimeRange(code) {
  const cfg = shiftCfgMap.value[code]
  if (cfg?.startTime && cfg?.endTime) return `${cfg.startTime}-${cfg.endTime}`
  if (code === 'MORNING') return '07:00-19:00'
  if (code === 'NIGHT') return '19:00-07:00'
  if (code === 'FLEX') return '09:00-18:00'
  return ''
}

function cellTooltip(row, d, cell) {
  const range = (cell?.startTime && cell?.endTime) ? `${cell.startTime}-${cell.endTime}` : shiftTimeRange(cell?.shiftCode)
  return `${row.name} ${d.date}：${cell?.shiftName || ''}${range ? ` (${range})` : ''}`
}

function shiftMonth(delta) {
  const [y, m] = month.value.split('-').map(Number)
  const d = new Date(y, m - 1 + delta, 1)
  month.value = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
}

async function loadMonthly() {
  loading.value = true
  try {
    const res = await parkStaffApi.monthlyRoster({
      month: month.value,
      unitName: filter.unitName || undefined,
      keyword: filter.keyword || undefined
    })
    days.value = res?.days || []
    rows.value = res?.rows || []
    availableMonths.value = res?.availableMonths || [month.value]
    shiftConfigs.value = res?.shiftConfigs || []
    hasCustomMembers.value = !!res?.hasCustomMembers
    analytics.value = res?.analytics || {}
    if (subView.value === 'analytics') {
      await nextTick()
      renderCharts()
    }
  } finally {
    loading.value = false
  }
}

// ---- 增减排班人员（次月默认取员工信息表在职人员） ----
const allStaffCache = ref([])
const memberDlg = reactive({
  visible: false,
  saving: false,
  mode: 'existing',
  staffId: null,
  newStaff: { name: '', position: '', phone: '', unitName: '' }
})
const candidateStaffList = computed(() => {
  const inMonth = new Set(rows.value.map((r) => r.staffId))
  return (allStaffCache.value || []).filter((st) => !inMonth.has(st.id))
})

async function openMemberDialog() {
  memberDlg.mode = 'existing'
  memberDlg.staffId = null
  memberDlg.newStaff = { name: '', position: '', phone: '', unitName: props.unitOptions?.[0] || '' }
  try {
    allStaffCache.value = (await parkStaffApi.list({})) || []
  } catch { allStaffCache.value = [] }
  if (!candidateStaffList.value.length) memberDlg.mode = 'new'
  memberDlg.visible = true
}

async function submitAddMember() {
  memberDlg.saving = true
  try {
    if (memberDlg.mode === 'existing') {
      if (!memberDlg.staffId) return ElMessage.warning('请选择要加入本月排班的员工')
      await parkStaffApi.addRosterMember({ month: month.value, staffId: memberDlg.staffId })
    } else {
      if (!memberDlg.newStaff.name?.trim()) return ElMessage.warning('请填写员工姓名')
      await parkStaffApi.addRosterMember({ month: month.value, ...memberDlg.newStaff })
      emit('staff-updated')
    }
    ElMessage.success(`已加入 ${month.value} 排班名单`)
    memberDlg.visible = false
    await loadMonthly()
  } finally {
    memberDlg.saving = false
  }
}

async function removeMemberFromMonth(row) {
  await ElMessageBox.confirm(
    `确定将「${row.name}」移出 ${month.value} 排班表并清空其本月班次？\n（不会删除员工档案，下个月排班表仍默认包含员工信息表中的在职员工）`,
    '移出本月排班人员',
    { type: 'warning', confirmButtonText: '确认移出', cancelButtonText: '取消' }
  )
  await parkStaffApi.removeRosterMember({ month: month.value, staffId: row.staffId, clearShifts: true })
  ElMessage.success(`已将「${row.name}」移出 ${month.value} 排班表`)
  await loadMonthly()
}

async function resetMembers() {
  await ElMessageBox.confirm(`将 ${month.value} 的排班名单恢复为「员工信息」表中的默认在职员工？`, '恢复默认名单', { type: 'info' })
  await parkStaffApi.resetRosterMembers({ month: month.value })
  ElMessage.success('已恢复为员工信息表默认名单')
  memberDlg.visible = false
  await loadMonthly()
}

// ---- 班次工作时间设置（早班 / 晚班 / 机动班） ----
const shiftCfgDlg = reactive({ visible: false, saving: false, list: [] })

async function openShiftConfigDialog() {
  const list = (await parkStaffApi.shiftConfigs()) || []
  shiftCfgDlg.list = list.map((c) => ({ ...c }))
  shiftCfgDlg.visible = true
}

async function saveShiftConfigs() {
  shiftCfgDlg.saving = true
  try {
    shiftConfigs.value = (await parkStaffApi.saveShiftConfigs(shiftCfgDlg.list)) || []
    ElMessage.success('早班 / 晚班 / 机动班工作时间已保存')
    shiftCfgDlg.visible = false
    await loadMonthly()
  } finally {
    shiftCfgDlg.saving = false
  }
}

// ---- 单格快速切班 ----
const cellDlg = reactive({ visible: false, staffId: null, staffName: '', date: '', shiftCode: '' })
function openCellPicker(row, d) {
  cellDlg.staffId = row.staffId
  cellDlg.staffName = row.name
  cellDlg.date = d.date
  cellDlg.shiftCode = row.days?.[String(d.day)]?.shiftCode || ''
  cellDlg.visible = true
}
async function saveSingleCell(code) {
  await parkStaffApi.saveShift({
    staffId: cellDlg.staffId,
    shiftDate: cellDlg.date,
    shiftCode: code
  })
  cellDlg.visible = false
  await loadMonthly()
}

// ---- 拖拽 / 手动上传排班表 ----
const dropActive = ref(false)
const uploadDlg = reactive({
  visible: false,
  uploading: false,
  fallbackMonth: currentMonthStr,
  unitName: '',
  result: null
})

async function doImportFile(rawFile) {
  if (!rawFile) return
  uploadDlg.uploading = true
  uploadDlg.result = null
  try {
    const fd = new FormData()
    fd.append('file', rawFile)
    fd.append('month', uploadDlg.fallbackMonth || month.value)
    if (uploadDlg.unitName?.trim()) fd.append('unitName', uploadDlg.unitName.trim())
    const res = await parkStaffApi.importRoster(fd)
    uploadDlg.result = res
    ElMessage.success(`排班表导入成功：共 ${res.monthCount} 个月、${res.shiftCount} 条排班记录`)
    emit('staff-updated')
    if (res?.focusMonth && res.focusMonth !== month.value) {
      month.value = res.focusMonth
    } else {
      await loadMonthly()
    }
  } finally {
    uploadDlg.uploading = false
  }
}

function onUploadSelect(uploadFile) {
  if (uploadFile?.raw) doImportFile(uploadFile.raw)
}

function onQuickDrop(e) {
  dropActive.value = false
  const file = e.dataTransfer?.files?.[0]
  if (file) {
    uploadDlg.fallbackMonth = month.value
    uploadDlg.visible = true
    doImportFile(file)
  }
}

// ---- 导出 / 模板下载 ----
async function downloadExcel(templateOnly) {
  const res = await parkStaffApi.exportRoster({
    month: month.value,
    unitName: filter.unitName || undefined,
    keyword: filter.keyword || undefined,
    templateOnly
  })
  const blob = res?.data instanceof Blob ? res.data : new Blob([res])
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = templateOnly ? `标准排班表导入模板_${month.value}.xlsx` : `员工排班表_${month.value}.xlsx`
  a.click()
  URL.revokeObjectURL(url)
}

// ---- 批量排班 & 复制上月 ----
const batchDlg = reactive({
  visible: false,
  saving: false,
  dateRange: [],
  form: { staffIds: [], shiftCode: 'MORNING' }
})
function openBatchDialog() {
  batchDlg.form.staffIds = []
  batchDlg.form.shiftCode = 'MORNING'
  batchDlg.dateRange = days.value.length ? [days.value[0].date, days.value[days.value.length - 1].date] : []
  batchDlg.visible = true
}
async function submitBatch() {
  if (!batchDlg.form.staffIds.length) return ElMessage.warning('请至少选择一名员工')
  if (!batchDlg.dateRange || batchDlg.dateRange.length !== 2) return ElMessage.warning('请选择日期范围')
  batchDlg.saving = true
  try {
    await parkStaffApi.batchShifts({
      staffIds: batchDlg.form.staffIds,
      startDate: batchDlg.dateRange[0],
      endDate: batchDlg.dateRange[1],
      shiftCode: batchDlg.form.shiftCode
    })
    ElMessage.success('批量排班完成')
    batchDlg.visible = false
    await loadMonthly()
  } finally {
    batchDlg.saving = false
  }
}

async function copyPrevMonth() {
  await ElMessageBox.confirm(`将上月排班复制到 ${month.value}（不会覆盖本月已有班次）？`, '复制上月排班', { type: 'info' })
  const res = await parkStaffApi.copyPrevMonth({ targetMonth: month.value, overwrite: false })
  ElMessage.success(`已复制 ${res?.count || 0} 条排班记录`)
  await loadMonthly()
}

// ---- ECharts 可视化图表 ----
const staffChartRef = ref(null)
const dailyChartRef = ref(null)
const pieChartRef = ref(null)
const posChartRef = ref(null)
let charts = []

function disposeCharts() {
  charts.forEach((c) => { try { c.dispose() } catch {} })
  charts = []
}

function renderCharts() {
  disposeCharts()
  if (staffChartRef.value) {
    const ch = echarts.init(staffChartRef.value)
    const names = rows.value.map((r) => r.name)
    ch.setOption({
      tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
      legend: { top: 0 },
      grid: { left: 40, right: 20, top: 34, bottom: 48 },
      xAxis: { type: 'category', data: names, axisLabel: { interval: 0, rotate: names.length > 10 ? 25 : 0 } },
      yAxis: { type: 'value', name: '天数' },
      series: [
        { name: '早班', type: 'bar', stack: 'tot', itemStyle: { color: '#3b82f6' }, data: rows.value.map((r) => r.morningDays) },
        { name: '晚班', type: 'bar', stack: 'tot', itemStyle: { color: '#7c3aed' }, data: rows.value.map((r) => r.nightDays) },
        { name: '机动班', type: 'bar', stack: 'tot', itemStyle: { color: '#0d9488' }, data: rows.value.map((r) => r.flexDays || 0) },
        { name: '白/中班', type: 'bar', stack: 'tot', itemStyle: { color: '#06b6d4' }, data: rows.value.map((r) => r.otherWorkDays) },
        { name: '休息', type: 'bar', stack: 'tot', itemStyle: { color: '#22c55e' }, data: rows.value.map((r) => r.restDays) },
        { name: '请假/病假', type: 'bar', stack: 'tot', itemStyle: { color: '#f59e0b' }, data: rows.value.map((r) => (r.sickDays || 0) + (r.leaveDays || 0)) }
      ]
    })
    charts.push(ch)
  }

  if (dailyChartRef.value) {
    const ch = echarts.init(dailyChartRef.value)
    ch.setOption({
      tooltip: { trigger: 'axis' },
      legend: { top: 0 },
      grid: { left: 40, right: 20, top: 34, bottom: 32 },
      xAxis: { type: 'category', data: days.value.map((d) => `${d.day}日`) },
      yAxis: { type: 'value', name: '人数', minInterval: 1 },
      series: [
        { name: '早班人数', type: 'bar', stack: 'duty', itemStyle: { color: '#60a5fa' }, data: days.value.map((d) => d.morningCount) },
        { name: '晚班人数', type: 'bar', stack: 'duty', itemStyle: { color: '#8b5cf6' }, data: days.value.map((d) => d.nightCount) },
        { name: '机动班人数', type: 'bar', stack: 'duty', itemStyle: { color: '#14b8a6' }, data: days.value.map((d) => d.flexCount || 0) },
        { name: '在岗总人数', type: 'line', smooth: true, itemStyle: { color: '#0f172a' }, data: days.value.map((d) => d.workCount) },
        { name: '休息人数', type: 'line', smooth: true, lineStyle: { type: 'dashed' }, itemStyle: { color: '#16a34a' }, data: days.value.map((d) => d.restCount) }
      ]
    })
    charts.push(ch)
  }

  if (pieChartRef.value) {
    const ch = echarts.init(pieChartRef.value)
    ch.setOption({
      tooltip: { trigger: 'item', formatter: '{b}: {c} 人次 ({d}%)' },
      legend: { bottom: 0 },
      series: [{
        type: 'pie',
        radius: ['42%', '70%'],
        center: ['50%', '44%'],
        label: { formatter: '{b}\n{d}%' },
        data: [
          { name: '早班', value: analytics.value.totalMorningShifts || 0, itemStyle: { color: '#3b82f6' } },
          { name: '晚班', value: analytics.value.totalNightShifts || 0, itemStyle: { color: '#7c3aed' } },
          { name: '机动班', value: analytics.value.totalFlexShifts || 0, itemStyle: { color: '#0d9488' } },
          { name: '白/中班', value: analytics.value.totalOtherWorkShifts || 0, itemStyle: { color: '#06b6d4' } },
          { name: '休息', value: analytics.value.totalRestShifts || 0, itemStyle: { color: '#22c55e' } },
          { name: '请假/病假', value: analytics.value.totalLeaveSickShifts || 0, itemStyle: { color: '#f59e0b' } }
        ].filter((x) => x.value > 0)
      }]
    })
    charts.push(ch)
  }

  if (posChartRef.value) {
    const ch = echarts.init(posChartRef.value)
    const pb = analytics.value.positionBreakdown || []
    ch.setOption({
      tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
      legend: { top: 0 },
      grid: { left: 50, right: 20, top: 34, bottom: 32 },
      xAxis: { type: 'category', data: pb.map((p) => `${p.position}(${p.staffCount}人)`) },
      yAxis: { type: 'value', name: '人·天' },
      series: [
        { name: '早班', type: 'bar', stack: 'p', itemStyle: { color: '#3b82f6' }, data: pb.map((p) => p.morningDays) },
        { name: '晚班', type: 'bar', stack: 'p', itemStyle: { color: '#7c3aed' }, data: pb.map((p) => p.nightDays) },
        { name: '休息', type: 'bar', stack: 'p', itemStyle: { color: '#22c55e' }, data: pb.map((p) => p.restDays) }
      ]
    })
    charts.push(ch)
  }
}

function handleResize() {
  charts.forEach((c) => { try { c.resize() } catch {} })
}

watch(month, () => loadMonthly())
watch(subView, async (v) => {
  if (v === 'analytics') {
    await nextTick()
    renderCharts()
  }
})

onMounted(() => {
  loadMonthly()
  window.addEventListener('resize', handleResize)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  disposeCharts()
})
</script>

<style scoped>
.roster-panel { display: flex; flex-direction: column; gap: 10px; }
.rp-bar {
  display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px;
  background: #fff; border: 1px solid #e5e7eb; border-radius: 10px; padding: 10px 12px;
}
.rp-left, .rp-right { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.month-pills {
  display: flex; flex-wrap: wrap; align-items: center; gap: 6px;
  background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 6px 10px;
}
.mp-label { font-size: 12px; color: #64748b; }

.kpi-strip { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 8px; }
.kpi-card {
  background: #fff; border: 1px solid #e5e7eb; border-radius: 10px; padding: 10px 12px;
  display: flex; flex-direction: column; gap: 2px;
}
.kpi-card span { font-size: 12px; color: #64748b; }
.kpi-card strong { font-size: 20px; color: #0f172a; font-variant-numeric: tabular-nums; }
.kpi-card small { font-size: 12px; font-weight: 500; color: #64748b; }
.kpi-card.blue strong { color: #2563eb; }
.kpi-card.ok strong { color: #16a34a; }
.kpi-card.warn { border-color: #fed7aa; background: #fff7ed; }
.kpi-card.warn strong { color: #ea580c; }

.quick-drop-bar {
  display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px;
  padding: 8px 12px; border: 1.5px dashed #cbd5e1; border-radius: 8px; background: #f8fafc;
  transition: all 0.15s;
}
.quick-drop-bar.is-over { border-color: #2563eb; background: #eff6ff; }
.qdb-left { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.qdb-hint { font-size: 12px; color: #64748b; margin-left: 6px; }
.shift-chip {
  display: inline-flex; align-items: center; justify-content: center;
  width: 22px; height: 22px; border-radius: 5px; font-size: 12px; font-weight: 700;
}

.matrix-card { background: #fff; border: 1px solid #e5e7eb; border-radius: 10px; overflow: hidden; }
.matrix-scroll { overflow-x: auto; }
.roster-table { width: 100%; border-collapse: separate; border-spacing: 0; font-size: 12px; }
.roster-table th, .roster-table td { border-right: 1px solid #e2e8f0; border-bottom: 1px solid #e2e8f0; padding: 4px 3px; white-space: nowrap; }
.roster-table thead th { background: #f1f5f9; color: #334155; font-weight: 600; text-align: center; }

.st-col { position: sticky; background: #fff; z-index: 4; }
thead .st-col { background: #f1f5f9; z-index: 7; }
.col-seq { left: 0; width: 40px; min-width: 40px; }
.col-name { left: 40px; width: 88px; min-width: 88px; padding-left: 6px !important; }
.col-pos { left: 128px; width: 76px; min-width: 76px; }
.col-phone { left: 204px; width: 102px; min-width: 102px; box-shadow: 2px 0 6px rgba(15, 23, 42, 0.06); }
.center { text-align: center; }
.nm-line { display: flex; align-items: center; gap: 4px; }
.streak-dot { font-size: 10px; padding: 0 4px; border-radius: 999px; background: #fee2e2; color: #dc2626; font-weight: 600; }

.day-th, .dow-th { min-width: 30px; width: 30px; text-align: center; }
.dow-th { font-size: 11px; color: #64748b; font-weight: 500; }
.weekend { background: #fefce8 !important; }
.today { background: #e0e7ff !important; }
.day-td { text-align: center; cursor: pointer; transition: background 0.12s; }
.day-td:hover { background: #eff6ff !important; }
.cell-badge {
  display: inline-flex; align-items: center; justify-content: center;
  width: 24px; height: 22px; border-radius: 5px; font-weight: 700; font-size: 12px;
}
.cell-empty { color: #cbd5e1; }

.sc-MORNING { background: #dbeafe; color: #1d4ed8; }
.sc-NIGHT { background: #ede9fe; color: #6d28d9; }
.sc-FLEX { background: #ccfbf1; color: #0f766e; }
.sc-REST { background: #dcfce7; color: #15803d; }
.sc-SICK { background: #fef3c7; color: #b45309; }
.sc-LEAVE { background: #ffedd5; color: #c2410c; }
.sc-ONBOARD { background: #cffafe; color: #0e7490; }
.sc-RESIGNED { background: #ffe4e6; color: #be123c; }
.sc-DAY { background: #e0f2fe; color: #0369a1; }
.sc-EVENING { background: #fae8ff; color: #a21caf; }

.shift-time-pill {
  display: inline-flex; align-items: center; gap: 4px;
  font-size: 12px; color: #334155; background: #fff; border: 1px solid #e2e8f0;
  padding: 2px 7px 2px 3px; border-radius: 6px;
}
.qdb-right { display: flex; align-items: center; gap: 8px; }
.rm-member-btn {
  margin-left: auto; border: none; background: transparent; color: #94a3b8;
  cursor: pointer; font-size: 14px; line-height: 1; padding: 0 3px; opacity: 0;
  transition: opacity 0.15s, color 0.15s;
}
.staff-row:hover .rm-member-btn { opacity: 1; }
.rm-member-btn:hover { color: #dc2626; }
.teal-txt { color: #0f766e; font-weight: 600; }
.qs-time { font-size: 10px; opacity: 0.85; }

.sum-th { min-width: 44px; background: #f8fafc !important; }
.sum-td { text-align: center; font-variant-numeric: tabular-nums; background: #fafbfd; }
.sum-work { background: #eff6ff !important; color: #1e40af; }
.blue-txt { color: #1d4ed8; font-weight: 600; }
.purple-txt { color: #6d28d9; font-weight: 600; }
.green-txt { color: #15803d; font-weight: 600; }
.amber-txt { color: #b45309; font-weight: 600; }
.muted { color: #64748b; font-size: 11px; }

.foot-row td { background: #f8fafc; text-align: center; font-variant-numeric: tabular-nums; }
.foot-label { left: 0; text-align: left !important; padding-left: 10px !important; font-weight: 600; color: #334155; background: #f8fafc !important; box-shadow: 2px 0 6px rgba(15, 23, 42, 0.06); }
.foot-total td { background: #eef2ff; color: #1e3a8a; }
.foot-td.zero { background: #fee2e2; color: #dc2626; font-weight: 700; }
.empty-td { text-align: center; padding: 36px; color: #94a3b8; }

.alerts-box { background: #fff; border: 1px solid #fecaca; border-radius: 10px; padding: 12px; }
.ab-title { font-size: 13px; font-weight: 700; color: #991b1b; margin-bottom: 8px; }
.ab-list { display: flex; flex-direction: column; gap: 6px; }

.charts-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 12px; }
.chart-card { background: #fff; border: 1px solid #e5e7eb; border-radius: 10px; padding: 12px 14px; }
.chart-card.span-2 { grid-column: span 2; }
.cc-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; font-size: 13.5px; color: #0f172a; }
.chart-box { height: 290px; width: 100%; }

.quick-shift-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; }
.qs-btn {
  display: flex; flex-direction: column; align-items: center; gap: 2px;
  padding: 10px 6px; border-radius: 8px; border: 2px solid transparent; cursor: pointer;
}
.qs-btn.active { border-color: #0f172a; }
.qs-short { font-size: 16px; font-weight: 800; }
.qs-name { font-size: 12px; }
.qs-foot { display: flex; justify-content: space-between; margin-top: 14px; }

.upload-area { padding: 24px 10px; text-align: center; }
.ua-title { font-size: 14px; font-weight: 600; color: #0f172a; }
.ua-sub { font-size: 12px; color: #64748b; margin-top: 6px; }
.upload-res {
  margin-top: 12px; padding: 10px 12px; border-radius: 8px;
  background: #f0fdf4; border: 1px solid #bbf7d0; color: #166534; font-size: 12.5px;
}
@media (max-width: 900px) {
  .charts-grid { grid-template-columns: 1fr; }
  .chart-card.span-2 { grid-column: span 1; }
}
@media (max-width: 767px) {
  /* 手机端仅保留姓名列吸顶，释放 31 天排班网格的可视滑动宽度 */
  .col-seq, .col-pos, .col-phone { position: static !important; left: auto !important; box-shadow: none !important; }
  .col-name { left: 0 !important; width: 78px; min-width: 78px; box-shadow: 2px 0 6px rgba(15, 23, 42, 0.08); }
  .day-th, .dow-th { min-width: 34px; width: 34px; }
  .day-td { height: 34px; }
  .cell-badge { width: 28px; height: 26px; font-size: 12.5px; }
  .qdb-hint { display: none; }
}
</style>
