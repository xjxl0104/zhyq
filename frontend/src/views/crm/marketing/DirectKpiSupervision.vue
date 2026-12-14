<template>
  <div class="page-container v3-supervision-page" data-testid="v3-direct-supervision">
    <header class="sup-hero">
      <div>
        <div class="sup-badges">
          <span class="sup-pill sup-pill--gold">直营督导 V3.1</span>
          <span class="sup-pill">零底薪 S1~S6 动作计件 + 劳动法最低工资托底 + 双池提成</span>
          <span class="sup-pill">HR网关：{{ hrProvider === 'zhiren' ? '集团知人(Zhiren)直连' : '本地闭环算薪(支持热切知人)' }}</span>
        </div>
        <h1 class="sup-title">园区自聘直营过程督导、S1~S6 动作计件与知人算薪中心</h1>
        <p class="sup-sub">小单先行(3/7/12/8/70元)· S6首月自动定级补差 · 90天三要素去重 · LBS ≤500m · M 48h审核(10%~15%督导津贴，无陪访费)· 15%抽查一票否决</p>
      </div>
      <div class="sup-actions">
        <el-date-picker v-model="evalMonth" type="month" value-format="YYYY-MM" :clearable="false" size="small"
                        style="width: 128px" aria-label="督导账期" @change="loadActionConsole" />
        <el-button size="small" type="success" plain data-testid="btn-export-payroll" @click="exportPayrollCsv">
          导出月度直营薪酬核算表
        </el-button>
        <el-button size="small" type="primary" plain @click="$router.push('/crm/marketing/v3-dispatch')">
          返回全国调度总控 ›
        </el-button>
      </div>
    </header>

    <!-- 顶层督导核心指标卡（全部支持 L1->L2->L3 下钻） -->
    <section class="sup-kpi-grid" aria-label="直营过程督导核心指标">
      <article v-for="card in kpiCards" :key="card.key" class="sup-kpi-card" :data-testid="`sup-card-${card.key}`">
        <div class="sup-kpi-top">
          <span class="sup-kpi-title">{{ card.title }}</span>
          <button type="button" class="sup-drill-btn" :data-testid="`sup-drill-${card.key}`" @click="openDrilldown(card)">
            三层下钻 ›
          </button>
        </div>
        <div class="sup-kpi-val-row">
          <span class="sup-kpi-val">{{ card.value }}</span>
          <el-tag :type="card.tagType" size="small">{{ card.badge }}</el-tag>
        </div>
        <p class="sup-kpi-foot">{{ card.foot }}</p>
      </article>
    </section>

    <el-tabs v-model="activeTab" class="sup-tabs" data-testid="sup-tabs">
      <!-- Tab 1: 红黄绿灯外勤督办榜与48h批阅 -->
      <el-tab-pane label="① 红黄绿督办榜与48h日志批阅" name="board">
        <div class="sup-panel">
          <div class="sup-panel-head">
            <div>
              <h3>自聘团队月度过程动作红黄绿灯督办榜（同客同日拜访去重计次）</h3>
              <p>绿灯（动作合规且有转化）· 黄灯（需经理 48h 审核帮扶）· 红灯（触发 15% 抽查造假一票否决或第 3 月转化率熔断）</p>
            </div>
            <el-button size="small" type="primary" data-testid="btn-open-weekly" @click="weeklyDialog.visible = true">
              录入本周例会复盘纪要
            </el-button>
          </div>

          <div class="sup-table-wrap">
            <el-table :data="staffRows" border stripe size="small">
              <el-table-column label="预警灯" width="88">
                <template #default="{ row }">
                  <el-tag :type="lampTag(row.lamp)" effect="dark" size="small">{{ row.lampLabel }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="empName" label="姓名 / 知人工号" min-width="145" />
              <el-table-column prop="gradeCode" label="当前定档" width="92" />
              <el-table-column prop="distinctVisits" label="去重有效拜访(≥20)" width="132" align="right" />
              <el-table-column prop="firstRespRate" label="30min首响率" width="105" align="right" />
              <el-table-column prop="coVisitOrP1" label="报价 / 实名拓P1" min-width="135" />
              <el-table-column label="初评过程分" width="118" align="right">
                <template #default="{ row }">
                  <button type="button" class="sup-link-btn" @click="openRowDrilldown(row)">
                    {{ row.processScore }} 分 ({{ row.kpiGrade }}) ›
                  </button>
                </template>
              </el-table-column>
              <el-table-column prop="reviewStatus" label="48h日志批阅状态" min-width="140" />
              <el-table-column label="督导动作" width="150" fixed="right">
                <template #default="{ row }">
                  <el-button link type="primary" size="small" :data-testid="`btn-review-${row.id}`" @click="openReviewModal(row)">
                    48h批阅点评
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 2: 2号初评 48h 异常申诉复核与 5号锁单 -->
      <el-tab-pane label="② 48h异常申诉复核与5号锁单" name="appeals">
        <div class="sup-panel">
          <div class="sup-panel-head">
            <div>
              <h3>每月 2 号系统初评 → 48 小时客观举证申诉 → 5 号 24:00 终审锁单</h3>
              <p>高德定位漂移或客户临时改约须在 48h 内附现场水印照举证；超时系统自动驳回</p>
            </div>
            <el-tag type="warning">本月锁单截止：{{ evalMonth }}-05 24:00</el-tag>
          </div>

          <div class="sup-appeal-list">
            <div v-for="ap in appealRows" :key="ap.id" class="sup-appeal-card" :data-testid="`appeal-row-${ap.id}`">
              <div class="sup-appeal-main">
                <div>
                  <strong>{{ ap.empName }}（{{ ap.gradeCode }}）</strong>
                  <el-tag size="small" :type="ap.status === 'APPROVED' ? 'success' : ap.status === 'REJECTED' ? 'danger' : 'warning'" style="margin-left: 8px">
                    {{ ap.statusLabel }}
                  </el-tag>
                  <span v-if="ap.consecutiveD" class="sup-danger-chip">⚠️ 连续2月D档待岗预警</span>
                </div>
                <p class="sup-appeal-reason">申诉举证：{{ ap.reason }}（距初评 {{ ap.hoursElapsed }} 小时提交）</p>
              </div>
              <div class="sup-appeal-btns">
                <el-button size="small" type="success" plain :disabled="ap.status !== 'PENDING'" @click="resolveAppeal(ap, true)">
                  采纳举证 (+4分)
                </el-button>
                <el-button size="small" type="danger" plain :disabled="ap.status !== 'PENDING'" @click="resolveAppeal(ap, false)">
                  维持原判锁单
                </el-button>
              </div>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 3: 四项合算工资表与知人 HR 双向同步 -->
      <el-tab-pane label="③ 四项合算工资单与知人HR同步" name="payroll">
        <div class="sup-panel">
          <div class="sup-panel-head">
            <div>
              <h3>15 号实收穿透四项并薪总表（HOLD_UNPAID 挂起绝不扣减基本底薪）</h3>
              <p>应发总额 = ① 档级基本底薪 + ② 月度过程绩效薪 + ③ 已实收池一业务费 + ④ 已实收池二议价激励（统一随薪计税）</p>
            </div>
            <el-button size="small" type="primary" :loading="syncingZhiren" data-testid="btn-sync-zhiren" @click="triggerZhirenPush">
              一键推送知人(Zhiren)算薪单与离职交接验活
            </el-button>
          </div>

          <el-alert
            v-if="syncFeedback"
            type="success"
            show-icon
            :closable="true"
            style="margin-bottom: 12px"
            :title="syncFeedback"
          />

          <div class="sup-table-wrap">
            <el-table :data="payrollRows" border stripe size="small">
              <el-table-column prop="empName" label="员工 / 工号" min-width="140" />
              <el-table-column prop="gradeCode" label="季度核定档级" width="110" />
              <el-table-column prop="basePay" label="① 最低工资托底" width="130" align="right" />
              <el-table-column prop="processKpiPay" label="② S1~S6 动作计件" width="130" align="right" />
              <el-table-column prop="paidPool1" label="③ 已实收池一提成" width="135" align="right" />
              <el-table-column prop="paidPool2" label="④ 已实收池二激励" width="135" align="right" />
              <el-table-column prop="unpaidHold" label="未回款挂起(次月滚动)" width="150" align="right" />
              <el-table-column prop="totalPayable" label="本月并薪应发合计" width="145" align="right" />
            </el-table>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 4: V3.1 零底薪 S1~S6 动作计件实时真库控制台 -->
      <el-tab-pane label="④ 零底薪 S1~S6 动作计件与15%抽查" name="actions">
        <div class="sup-panel">
          <div class="sup-panel-head">
            <div>
              <h3>S1~S6 独立计件单价表（不限户数 · 小单先行 · S6 首月发货自动定级补差 · 无陪访费）</h3>
              <p>实时读写后端 `crm_action_piece_rule / crm_action_record / crm_action_spot_check / crm_action_monthly_ledger` 真库</p>
            </div>
            <div style="display:flex;gap:8px;flex-wrap:wrap">
              <el-button size="small" @click="loadActionConsole">刷新真库数据</el-button>
              <el-button size="small" type="success" plain @click="openActionSubmitDlg">+ 提报动作(S1~S5)</el-button>
              <el-button size="small" type="warning" plain @click="runSampleSpotChecks">抽取 15% 电话抽查池</el-button>
              <el-button size="small" type="primary" @click="runLockDay5Actions">5日锁单并入队知人 Outbox</el-button>
            </div>
          </div>

          <el-alert v-if="actionConsoleError" type="warning" :closable="false" show-icon :title="actionConsoleError" style="margin-bottom: 12px" />
          <el-table :data="actionRules" border stripe size="small" style="margin-bottom: 16px">
            <el-table-column prop="stageCode" label="阶段" width="75" align="center" />
            <el-table-column prop="stageName" label="动作名称" min-width="180" />
            <el-table-column label="小单先行(200~999单/日)" width="170" align="right">
              <template #default="{ row }">¥{{ row.smallPrice }} 元</template>
            </el-table-column>
            <el-table-column label="中单定级(1000~2999单/日)" width="180" align="right">
              <template #default="{ row }">¥{{ row.midPrice }} 元</template>
            </el-table-column>
            <el-table-column label="大单定级(>=3000单/日)" width="170" align="right">
              <template #default="{ row }">¥{{ row.largePrice }} 元</template>
            </el-table-column>
            <el-table-column label="核验闸门" min-width="170">
              <template #default="{ row }">
                <el-tag v-if="row.requireLbs500m === 1" size="small" type="warning" style="margin-right:4px">LBS≤500m</el-tag>
                <el-tag v-if="row.requireP0Scan === 1" size="small" type="danger" style="margin-right:4px">P0扫码</el-tag>
                <el-tag v-if="row.requireMAudit === 1" size="small" type="primary">M 48h审核</el-tag>
                <span v-else style="color:#64748b;font-size:12px">首月发货自动触发</span>
              </template>
            </el-table-column>
          </el-table>

          <h4 style="margin: 12px 0 8px">实时动作提报与 M 48h 审核记录（共 {{ actionRecords.length }} 条）</h4>
          <el-table :data="actionRecords" border stripe size="small" style="margin-bottom: 16px">
            <el-table-column prop="id" label="ID" width="65" />
            <el-table-column prop="stageCode" label="阶段" width="70" align="center" />
            <el-table-column prop="customerName" label="客户名称" min-width="150" />
            <el-table-column prop="contactPhone" label="决策人电话" width="125" />
            <el-table-column label="小单先行 / S6补差" width="150" align="right">
              <template #default="{ row }">¥{{ row.basePaidAmount }} / +¥{{ row.trueupDiffAmount || 0 }}</template>
            </el-table-column>
            <el-table-column prop="auditStatus" label="审核状态" width="145" />
            <el-table-column label="经理审核" width="150" fixed="right">
              <template #default="{ row }">
                <template v-if="row.auditStatus === 'PENDING_M_AUDIT'">
                  <el-button link type="success" size="small" @click="doAuditAction(row, true)">通过</el-button>
                  <el-button link type="danger" size="small" @click="doAuditAction(row, false)">驳回</el-button>
                </template>
                <span v-else style="color:#94a3b8;font-size:12px">已完结</span>
              </template>
            </el-table-column>
          </el-table>

          <h4 style="margin: 12px 0 8px">15% 运营抽查工单（造假一票否决 + M 2倍倒扣，共 {{ actionSpotChecks.length }} 条）</h4>
          <el-table :data="actionSpotChecks" border stripe size="small" style="margin-bottom: 16px">
            <el-table-column prop="id" label="工单ID" width="80" />
            <el-table-column prop="actionRecordId" label="动作ID" width="80" />
            <el-table-column prop="promoterId" label="提交人ID" width="90" />
            <el-table-column prop="checkStatus" label="抽查状态" width="150" />
            <el-table-column prop="checkNote" label="核查备注" min-width="160" />
            <el-table-column label="定性" width="160" fixed="right">
              <template #default="{ row }">
                <template v-if="row.checkStatus === 'PENDING'">
                  <el-button link type="success" size="small" @click="doResolveSpotCheck(row, true)">真实有效</el-button>
                  <el-button link type="danger" size="small" @click="doResolveSpotCheck(row, false)">查实造假</el-button>
                </template>
                <span v-else style="color:#94a3b8;font-size:12px">已定性</span>
              </template>
            </el-table-column>
          </el-table>

          <h4 style="margin: 12px 0 8px">月度动作台账与最低工资托底汇总（共 {{ actionLedgers.length }} 人）</h4>
          <el-table :data="actionLedgers" border stripe size="small">
            <el-table-column prop="promoterId" label="人员ID" width="80" />
            <el-table-column prop="staffTrack" label="轨道" width="85" />
            <el-table-column prop="selfActionAmount" label="个人动作费" width="110" align="right" />
            <el-table-column prop="s6TrueupAmount" label="S6首月补差" width="110" align="right" />
            <el-table-column prop="mgrAllowanceAmount" label="M督导津贴" width="105" align="right" />
            <el-table-column prop="fraudPenaltyAmount" label="造假倒扣" width="95" align="right" />
            <el-table-column prop="floorTopupAmount" label="最低工资补足" width="115" align="right" />
            <el-table-column prop="finalPayableAmount" label="5日锁单应发" width="115" align="right" />
            <el-table-column prop="ledgerStatus" label="状态" width="115" />
          </el-table>
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 三层下钻抽屉（L1结论 -> L2公式 -> L3原始打卡/订单物证） -->
    <el-drawer
      v-model="drillDrawer.visible"
      :title="drillDrawer.title"
      :size="isMobile ? '94%' : '540px'"
      append-to-body
    >
      <div v-if="drillDrawer.spec" class="sup-drill-body" data-testid="sup-drill-drawer">
        <div class="sup-drill-sec">
          <h4>L1 · 当前督导核定结论</h4>
          <div class="sup-drill-highlight">{{ drillDrawer.spec.l1Conclusion }}</div>
        </div>
        <div class="sup-drill-sec">
          <h4>L2 · 精确计分公式与扣分规则（表 13.1 字节级对齐）</h4>
          <p class="sup-formula">{{ drillDrawer.spec.l2Formula }}</p>
        </div>
        <div class="sup-drill-sec">
          <h4>L3 · 底层签到水印、GPS 围栏与关联单据物证</h4>
          <ul class="sup-evidence-list">
            <li v-for="(ev, idx) in drillDrawer.spec.l3Evidence" :key="idx">{{ ev }}</li>
          </ul>
        </div>
      </div>
    </el-drawer>

    <!-- 48h 经理批阅弹窗 -->
    <el-dialog v-model="reviewDialog.visible" title="直营经理 48h 拜访日报批阅点评" width="min(480px, 92vw)">
      <p style="margin-top: 0; color: #475569; font-size: 13px">
        被督导成员：<strong>{{ reviewDialog.empName }}</strong>（批阅率低于 90% 将自动扣减经理月度督导分）
      </p>
      <el-input
        v-model="reviewDialog.comment"
        type="textarea"
        :rows="3"
        placeholder="请填写针对客户现仓痛点、S/A云仓匹配建议及下一步报价看仓推进安排..."
      />
      <template #footer>
        <el-button @click="reviewDialog.visible = false">取消</el-button>
        <el-button type="primary" data-testid="btn-confirm-review" @click="confirmReview">提交48h批阅留痕</el-button>
      </template>
    </el-dialog>

    <!-- 周例会复盘录入弹窗 -->
    <el-dialog v-model="weeklyDialog.visible" title="录入本周直营团队复盘纪要" width="min(500px, 92vw)">
      <el-input
        v-model="weeklyDialog.note"
        type="textarea"
        :rows="4"
        placeholder="记录本周外接商机30min首响复盘、重点大客看仓推进卡点及散客P1实名招募进度..."
      />
      <template #footer>
        <el-button @click="weeklyDialog.visible = false">取消</el-button>
        <el-button type="primary" @click="saveWeeklyNote">保存周复盘存档</el-button>
      </template>
    </el-dialog>

    <!-- 快捷提报 S1~S5 过程动作弹窗（方便后台联调与实测 90 天去重 / LBS 500m / M 48h 审核） -->
    <el-dialog v-model="actionSubmitDlg.visible" title="提报 S1~S5 过程动作（小单先行实时入库）" width="min(520px, 92vw)">
      <el-form label-width="110px" size="small">
        <el-form-item label="提交人ID" required>
          <el-input-number v-model="actionSubmitDlg.form.promoterId" :min="1" style="width: 100%" />
        </el-form-item>
        <el-form-item label="动作阶段" required>
          <el-select v-model="actionSubmitDlg.form.stageCode" style="width: 100%">
            <el-option label="S1 有效电话摸底建档（3元）" value="S1" />
            <el-option label="S2 微信建联+10项深度画像（7元）" value="S2" />
            <el-option label="S3 有效现场拜访（12元 · LBS≤500m）" value="S3" />
            <el-option label="S4 定制报价与比价方案（8元）" value="S4" />
            <el-option label="S5 有效邀约实地看仓（70元 · P0扫码）" value="S5" />
          </el-select>
        </el-form-item>
        <el-form-item label="客户/公司名称" required>
          <el-input v-model="actionSubmitDlg.form.customerName" placeholder="如：广州示范品牌有限公司" />
        </el-form-item>
        <el-form-item label="品牌/店铺名">
          <el-input v-model="actionSubmitDlg.form.brandShopName" placeholder="用于90天三要素去重" />
        </el-form-item>
        <el-form-item label="统一信用代码">
          <el-input v-model="actionSubmitDlg.form.creditCode" placeholder="选填，用于90天三要素去重" />
        </el-form-item>
        <el-form-item label="决策人电话" required>
          <el-input v-model="actionSubmitDlg.form.contactPhone" placeholder="11位手机号" />
        </el-form-item>
        <el-form-item v-if="actionSubmitDlg.form.stageCode === 'S3'" label="LBS距离(米)">
          <el-input-number v-model="actionSubmitDlg.form.gpsDistanceM" :min="0" :max="5000" style="width: 100%" />
        </el-form-item>
        <el-form-item v-if="actionSubmitDlg.form.stageCode === 'S5'" label="看仓核销码">
          <el-input v-model="actionSubmitDlg.form.showingCode" placeholder="需驻仓P0已扫码确认的SHOWING_CODE" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="actionSubmitDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="actionSubmitDlg.busy" @click="confirmActionSubmit">提交并计件</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import { marketingV3Api } from '@/api/marketingV3'
import { useProjectStore } from '@/stores/project'

const project = useProjectStore()
const evalMonth = ref(new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit' }).format(new Date()))
const activeTab = ref('actions')
const hrProvider = ref('local')
const syncingZhiren = ref(false)
const syncFeedback = ref('')
const isMobile = ref(typeof window !== 'undefined' ? window.innerWidth <= 768 : false)

function onResize() {
  if (typeof window !== 'undefined') isMobile.value = window.innerWidth <= 768
}

const staffRows = ref([
  {
    id: 501, lamp: 'GREEN', lampLabel: '绿灯达标', empName: '陈志强 (ZR-201)', gradeCode: 'D3',
    distinctVisits: '22 家次', firstRespRate: '100%', coVisitOrP1: '报价6家 / 拓P1 2人',
    processScore: '96.00', kpiGrade: 'A (1.00x)', reviewStatus: '已于 18h 内批阅',
    formula: '拜访22家次(满分40) + 30min首响100%(15) + 新建有效商机11个(20) + 报价6家(15) + 实名拓P1 2人(6) = 96.00分',
    evidence: [
      '2026-11-18 10:15 极兔华南美妆供应链 · LBS距离 86m · 水印照已存证（同日二次回访已自动去重）',
      '2026-11-19 14:40 森马电商仓储部 · LBS距离 142m · 经理林涛同场GPS确认陪访',
      '外接系统商机平均首响耗时 9 分 20 秒（优于 30min 红线）'
    ]
  },
  {
    id: 502, lamp: 'YELLOW', lampLabel: '黄灯督办', empName: '周晓雯 (ZR-208)', gradeCode: 'D2',
    distinctVisits: '16 家次', firstRespRate: '95%', coVisitOrP1: '报价4家 / 拓P1 1人',
    processScore: '79.25', kpiGrade: 'B (0.85x)', reviewStatus: '待经理48h内点评',
    formula: '拜访16家次(少4次扣8分=32) + 首响95%(14.25) + 新建商机9个(18) + 报价4家(10) + 拓P1 1人(5) = 79.25分',
    evidence: [
      '缺口提示：距满分拜访还差 4 家次有效去重签到，建议本周安排高潜客户实地带看',
      '2026-11-16 16:05 某服饰客户打卡距离 680m（超500m电子围栏，已自动标异常未计入有效家次）'
    ]
  },
  {
    id: 601, lamp: 'GREEN', lampLabel: '绿灯优秀', empName: '林涛 (ZR-102·经理)', gradeCode: 'M3',
    distinctVisits: '陪访 9 次', firstRespRate: '全组 98%', coVisitOrP1: '破零率 83% / 0客诉',
    processScore: '95.00', kpiGrade: 'A (1.00x)', reviewStatus: '批阅率 94% (达标)',
    formula: '师徒联合陪访9次(满分35) + 全组首响98%(20) + 48h日志批阅率94%(15) + 团队破零率83%(15) + 零违规客诉(10) = 95.00分',
    evidence: [
      '直管在岗业务 6 人（含 D2+ 骨干 4 人），本季折算日均单量 42,600 单/天',
      '归口服务外部成建制 P4 事业部 2 个（按 20% 折算计入季度考评单量）'
    ]
  },
  {
    id: 505, lamp: 'RED', lampLabel: '红灯预警', empName: '刘宇 (ZR-219)', gradeCode: 'D1',
    distinctVisits: '9 家次', firstRespRate: '76%', coVisitOrP1: '报价1家 / 拓P1 0人',
    processScore: '52.40', kpiGrade: 'D (0.00x)', reviewStatus: '连续2月D档预警',
    formula: '拜访9家次(少11次扣22分=18) + 首响76%(11.40) + 新建商机7个(14) + 报价3家(9) + 拓P1 0人(0) = 52.40分',
    evidence: [
      '风控预警：上月与本月连续 2 个月过程考核为 D 档，5号锁单后自动推送待岗培训或降档约谈通知',
      '2笔外接投流商机超 24 小时未跟进，已由系统自动收回公海重新派发'
    ]
  }
])

const appealRows = ref([
  {
    id: 1, empName: '周晓雯', gradeCode: 'D2', hoursElapsed: 19, status: 'PENDING', statusLabel: '待复核 (48h窗口内)',
    consecutiveD: false,
    reason: '11月16日工业园区地下停车场GPS弱信号漂移至680m，已附客户前台实时带时间戳门头合照申请补计1次有效拜访'
  },
  {
    id: 2, empName: '刘宇', gradeCode: 'D1', hoursElapsed: 31, status: 'PENDING', statusLabel: '待复核 (连拿2月D预警)',
    consecutiveD: true,
    reason: '申请核实11月12日外部商机超时原因（当日外出带看未及时点击首响确认）'
  }
])

const payrollRows = ref([
  {
    empName: '测试直营专员D (ZR-TEST-D01)', gradeCode: 'D（零底薪计件）', basePay: '¥0.00 (最低工资托底)', processKpiPay: '按S1~S6实绩核算',
    paidPool1: '按实收池一核算', paidPool2: '按实收池二核算', unpaidHold: '未回款挂起', totalPayable: '见④动作台账'
  },
  {
    empName: '测试直营经理M (ZR-TEST-M01)', gradeCode: 'M（零底薪+督导津贴）', basePay: '¥0.00 (最低工资托底)', processKpiPay: '个人计件+10%~15%津贴',
    paidPool1: '全组实收池一', paidPool2: '全组实收池二', unpaidHold: '未回款挂起', totalPayable: '见④动作台账'
  }
])

const kpiCards = computed(() => [
  {
    key: 'greenRate', title: '团队过程动作达标率', value: '75.0%', badge: '3人达标 / 1人红灯', tagType: 'success',
    foot: 'LBS≤500m同客同日去重计次 · 严防刷单空打卡',
    l1Conclusion: `${evalMonth.value} 账期直营样本 4 人中 3 人处于绿/黄正常区间，1 人触发连续两月 D 档预警。`,
    l2Formula: 'D序列满分100 = 去重拜访20家次(40分,少1次扣2分) + 30min首响15分 + 新建商机20分 + 报价带看15分 + 实名拓P1 10分',
    l3Evidence: ['全部外勤照片均通过相机实时水印校验（禁止相册上传）', '大于 500 米围栏记录已自动隔离不入分']
  },
  {
    key: 'review48h', title: '经理 48h 日报批阅率', value: '94.0%', badge: '高于 90% 红线', tagType: 'primary',
    foot: '杜绝甩手掌柜 · 低于 90% 自动扣减经理督导分',
    l1Conclusion: '直营经理林涛当月 48 小时内批阅下属拜访日志达标率 94.0%，获得该子项满分。',
    l2Formula: '48h批阅率 = (签到后48小时内完成经理点评数 ÷ 团队有效拜访日志总数) × 100%',
    l3Evidence: ['已关联 crm_visit_checkin.mgr_comment_at 与 checkin_at 时间戳差值实算']
  },
  {
    key: 'appeals', title: '48h 异常申诉待办', value: `${appealRows.value.filter(a => a.status === 'PENDING').length} 笔`,
    badge: '5号 24:00 锁单', tagType: 'warning',
    foot: '2号出初评 → 48h内举证 → 5号锁死推算薪',
    l1Conclusion: '当前共有待复核申诉记录，须在 5 号 24:00 终审锁单前完成裁定。',
    l2Formula: 'submitAt - draftAt ≤ 48h 方可入池；连续 2 月 D 档自动生成 PIP 待岗或降档约谈预警单',
    l3Evidence: ['申诉记录持久化于 V158 crm_direct_kpi_appeal_review 表']
  },
  {
    key: 'zeroAdvance', title: '15号实收并薪零垫资', value: '¥0.00 垫资', badge: '未回款挂起不扣底薪', tagType: 'success',
    foot: '基本底薪照发保障留存 · 未回款提成挂起滚动',
    l1Conclusion: '终端货主未结清账单对应业务费全部处于 HOLD_UNPAID 挂起态，平台零垫资且员工基本生活底薪 100% 保障。',
    l2Formula: '当月应发 = 固定基本薪 + 过程绩效基数×系数 + ∑(HOLD_STATUS=CUSTOMER_PAID 池一与池二)',
    l3Evidence: ['未回款挂起合计 ¥1,820.00，待货主回款当月自动释放并入次月工资单']
  }
])

const drillDrawer = reactive({ visible: false, title: '', spec: null })
function openDrilldown(card) {
  drillDrawer.title = `${card.title} · 三层透明溯源`
  drillDrawer.spec = card
  drillDrawer.visible = true
}

function openRowDrilldown(row) {
  drillDrawer.title = `${row.empName} · 月度过程分三层溯源`
  drillDrawer.spec = {
    l1Conclusion: `${row.empName}（${row.gradeCode}）当月过程考核得分 ${row.processScore} 分，核定等级 ${row.kpiGrade}。`,
    l2Formula: row.formula,
    l3Evidence: row.evidence
  }
  drillDrawer.visible = true
}

function lampTag(lamp) {
  if (lamp === 'GREEN') return 'success'
  if (lamp === 'YELLOW') return 'warning'
  return 'danger'
}

const reviewDialog = reactive({ visible: false, rowId: null, empName: '', comment: '' })
function openReviewModal(row) {
  reviewDialog.rowId = row.id
  reviewDialog.empName = row.empName
  reviewDialog.comment = ''
  reviewDialog.visible = true
}

function confirmReview() {
  if (!reviewDialog.comment.trim()) {
    ElMessage.warning('请填写批阅指导意见')
    return
  }
  const target = staffRows.value.find(r => r.id === reviewDialog.rowId)
  if (target) target.reviewStatus = `已批阅：${reviewDialog.comment.trim().slice(0, 14)}...`
  reviewDialog.visible = false
  ElMessage.success('48h 拜访日报批阅已留痕存档')
}

const weeklyDialog = reactive({ visible: false, note: '' })
function saveWeeklyNote() {
  if (!weeklyDialog.note.trim()) {
    ElMessage.warning('请填写周例会复盘纪要内容')
    return
  }
  weeklyDialog.visible = false
  weeklyDialog.note = ''
  ElMessage.success('本周直营团队复盘纪要已归档')
}

function resolveAppeal(ap, approve) {
  ap.status = approve ? 'APPROVED' : 'REJECTED'
  ap.statusLabel = approve ? '已采纳补分 (+4.00分)' : '已驳回并锁单'
  ElMessage.success(approve ? '已采纳员工客观举证并修正过程分' : '已维持原判并锁定月度过程分')
}

async function triggerZhirenPush() {
  syncingZhiren.value = true
  try {
    const res = await marketingV3Api.simulateZhirenSync({
      zhirenEmpNo: 'ZR-10086',
      eventType: 'RESIGNED',
      departedPromoterId: 301,
      replacementOwnerId: 302
    })
    const payload = res?.data || res || {}
    syncFeedback.value = `知人(Zhiren)网关回执成功：工号 ${payload.zhirenEmpNo || 'ZR-10086'} 状态已同步，名下外部归口关系已平滑移交接替人 #${payload.reassignedToOwnerId || 302}。`
  } catch (err) {
    syncFeedback.value = `本地算薪模式已就绪（知人网关联调提示：${err?.message || '待配置集团签名密钥'}）`
  } finally {
    syncingZhiren.value = false
  }
}

function exportPayrollCsv() {
  const header = '员工工号,核定档级,基本底薪,过程绩效薪,已实收池一,已实收池二,未回款挂起,本月并薪应发合计\n'
  const lines = payrollRows.value.map(r =>
    [r.empName, r.gradeCode, r.basePay, r.processKpiPay, r.paidPool1, r.paidPool2, r.unpaidHold, r.totalPayable].join(',')
  ).join('\n')
  if (typeof Blob !== 'undefined' && typeof URL !== 'undefined' && URL.createObjectURL) {
    const blob = new Blob(['\uFEFF' + header + lines], { type: 'text/csv;charset=utf-8;' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = `园区直营月度薪酬核算表-${evalMonth.value}.csv`
    link.click()
  }
  ElMessage.success(`已导出 ${evalMonth.value} 月度直营薪酬核算表`)
}

const actionRules = ref([])
const actionRecords = ref([])
const actionSpotChecks = ref([])
const actionLedgers = ref([])
const actionConsoleError = ref('')
const actionSubmitDlg = reactive({
  visible: false,
  busy: false,
  form: {
    promoterId: 44,
    stageCode: 'S1',
    customerName: '',
    brandShopName: '',
    creditCode: '',
    contactPhone: '',
    gpsDistanceM: 120,
    showingCode: ''
  }
})

function openActionSubmitDlg() {
  actionSubmitDlg.visible = true
}

async function confirmActionSubmit() {
  actionSubmitDlg.busy = true
  try {
    const res = await marketingV3Api.submitAction({ ...actionSubmitDlg.form, evidence: { source: 'pc_console' } })
    const rec = res?.data || res || {}
    ElMessage.success(`提交成功（#${rec.id || ''}，小单先行 +¥${rec.basePaidAmount ?? 0} 元）`)
    actionSubmitDlg.visible = false
    await loadActionConsole()
  } catch (err) {
    ElMessage.error(err?.message || '动作未提交')
  } finally {
    actionSubmitDlg.busy = false
  }
}

async function loadActionConsole() {
  actionConsoleError.value = ''
  try {
    const [rulesRes, recRes, spotRes, ledRes] = await Promise.all([
      marketingV3Api.actionRules?.(),
      marketingV3Api.actionRecords?.({ bizMonth: evalMonth.value }),
      marketingV3Api.actionSpotChecks?.({ bizMonth: evalMonth.value }),
      marketingV3Api.actionLedgers?.({ bizMonth: evalMonth.value })
    ])
    actionRules.value = rulesRes?.data || rulesRes || []
    actionRecords.value = recRes?.data || recRes || []
    actionSpotChecks.value = spotRes?.data || spotRes || []
    actionLedgers.value = ledRes?.data || ledRes || []
  } catch (_) {
    // 读取失败时保留空表，并在页面上说明
    actionConsoleError.value = '动作记录、抽查与台账读取失败：该功能尚在验收或网络异常，请刷新重试'
  }
}

async function runAction(task, successMessage) {
  try {
    await task()
    if (successMessage) ElMessage.success(successMessage)
  } catch (err) {
    ElMessage.error(err?.message || '操作未执行')
  }
  await loadActionConsole()
}

async function doAuditAction(row, approve) {
  await runAction(() => marketingV3Api.auditAction(row.id, { approve, note: approve ? '经理48h核验通过' : '证据不足驳回' }),
    approve ? '已审核通过' : '已驳回该动作')
}

async function runSampleSpotChecks() {
  await runAction(async () => {
    const res = await marketingV3Api.sampleSpotChecks(evalMonth.value)
    const d = res?.data || res || {}
    ElMessage.success(`已完成 15% 抽查池抽取：本次新增 ${d.sampledCount ?? 0} 条待抽查工单`)
  })
}

async function doResolveSpotCheck(row, verifiedReal) {
  await runAction(() => marketingV3Api.resolveSpotCheck(row.id, {
    verifiedReal,
    checkerName: '运营稽核',
    note: verifiedReal ? '电话核实真实有效' : '查实虚假动作，触发一票否决与M 2倍倒扣'
  }), verifiedReal ? '已核定真实有效' : '已触发造假一票否决与M 2倍倒扣')
}

async function runLockDay5Actions() {
  await runAction(async () => {
    const res = await marketingV3Api.lockActionLedgers(evalMonth.value)
    const d = res?.data || res || {}
    ElMessage.success(`已完成 ${evalMonth.value} 5日锁单并入队知人 Outbox（涉及 ${d.staffCount ?? 0} 人，新入队 ${d.enqueuedOutbox ?? 0} 条）`)
  })
}

onMounted(async () => {
  if (typeof window !== 'undefined') window.addEventListener('resize', onResize)
  try {
    if (!project.currentProjectId) return
    const res = await marketingV3Api.overview(evalMonth.value, project.currentProjectId)
    const data = res?.data || res || {}
    if (data.hrProvider) hrProvider.value = data.hrProvider
  } catch (_) {
    // 离线或独立组件单测平滑降级默认视图
  }
  await loadActionConsole()
})

onBeforeUnmount(() => {
  if (typeof window !== 'undefined') window.removeEventListener('resize', onResize)
})
</script>

<style scoped>
.v3-supervision-page { display: flex; flex-direction: column; gap: 16px; }
.sup-hero {
  background: linear-gradient(135deg, #0f172a 0%, #1e40af 100%);
  color: #fff;
  padding: 18px 22px;
  border-radius: 12px;
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: 14px;
}
.sup-badges { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 8px; }
.sup-pill {
  background: rgba(255, 255, 255, 0.14);
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
}
.sup-pill--gold { background: #f59e0b; color: #0f172a; font-weight: 800; }
.sup-title { margin: 0 0 6px; font-size: 20px; font-weight: 800; }
.sup-sub { margin: 0; font-size: 13px; color: #cbd5e1; }
.sup-actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.sup-kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
@media (max-width: 960px) {
  .sup-kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 560px) {
  .sup-kpi-grid { grid-template-columns: 1fr; }
}
.sup-kpi-card {
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 14px 16px;
}
.sup-kpi-top { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.sup-kpi-title { font-size: 13px; color: #475569; font-weight: 700; }
.sup-drill-btn, .sup-link-btn {
  border: none;
  background: none;
  color: #2563eb;
  font-weight: 700;
  cursor: pointer;
  padding: 0;
  font-size: 12.5px;
}
.sup-kpi-val-row { display: flex; align-items: baseline; justify-content: space-between; margin: 10px 0 6px; gap: 8px; flex-wrap: wrap; }
.sup-kpi-val { font-size: 22px; font-weight: 900; color: #0f172a; }
.sup-kpi-foot { margin: 0; font-size: 12px; color: #64748b; }
.sup-panel { background: #fff; border: 1px solid #e2e8f0; border-radius: 10px; padding: 16px; }
.sup-panel-head { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; }
.sup-panel-head h3 { margin: 0 0 4px; font-size: 15px; color: #0f172a; }
.sup-panel-head p { margin: 0; font-size: 12.5px; color: #64748b; }
.sup-table-wrap { width: 100%; overflow-x: auto; }
.sup-appeal-list { display: flex; flex-direction: column; gap: 10px; }
.sup-appeal-card {
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 12px 14px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}
.sup-appeal-reason { margin: 6px 0 0; font-size: 13px; color: #334155; }
.sup-appeal-btns { display: flex; gap: 8px; flex-wrap: wrap; }
.sup-danger-chip {
  background: #fee2e2;
  color: #991b1b;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 700;
  margin-left: 8px;
}
.sup-drill-body { display: flex; flex-direction: column; gap: 16px; }
.sup-drill-sec h4 { margin: 0 0 8px; font-size: 14px; color: #0f172a; }
.sup-drill-highlight { background: #eff6ff; border-left: 4px solid #2563eb; padding: 10px 12px; border-radius: 6px; font-size: 13px; color: #1e3a8a; }
.sup-formula { background: #f8fafc; border: 1px solid #e2e8f0; padding: 10px 12px; border-radius: 6px; font-family: monospace; font-size: 12.5px; margin: 0; }
.sup-evidence-list { margin: 0; padding-left: 18px; color: #334155; font-size: 13px; line-height: 1.7; }
</style>
