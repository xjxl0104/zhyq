<template>
  <div class="page-container v3-dispatch-hub" data-testid="v3-dispatch-hub">
    <header class="v3-hero">
      <div class="v3-hero-main">
        <div class="v3-badge-row">
          <span class="v3-pill v3-pill--gold">平台总控 V3.1</span>
          <span class="v3-pill">100% 平台主签 · 零重资产无限云仓</span>
          <span class="v3-pill">算薪网关：{{ overview.hrProvider === 'zhiren' ? '集团知人(Zhiren)直连' : '本地闭环算薪(可无缝切知人)' }}</span>
        </div>
        <h1 class="v3-title">全国云仓供应链调度与双轨招商绩效总控台</h1>
        <p class="v3-sub">滴滴式 S/A/B/C 服务分动态派单 · 180 天带看锁防切单 · 一单主签全国多仓合并累进 · 双轨团队与 15 号实收穿透</p>
      </div>
      <div class="v3-hero-actions">
        <el-tag size="small" :type="overview.dataSourceMode === 'LIVE_MYSQL_DB' ? 'success' : 'info'">
          {{ overview.dataSourceMode === 'LIVE_MYSQL_DB' ? '真库实盘聚合' : 'V3.1标准精算基线' }}
        </el-tag>
        <el-date-picker v-model="evalMonth" type="month" value-format="YYYY-MM" :clearable="false" size="small"
                        style="width: 132px" aria-label="核算月份" @change="loadOverview" />
        <el-button size="small" type="warning" plain data-testid="btn-go-supervision" @click="router.push('/crm/marketing/v3-direct-kpi')">
          直营过程督导专页 ›
        </el-button>
        <el-button size="small" type="primary" plain :loading="loading" @click="loadOverview">刷新同源数据</el-button>
      </div>
    </header>

    <!-- 异常态提示 -->
    <el-alert
      v-if="loadError"
      type="error"
      show-icon
      :closable="false"
      class="v3-error-banner"
      :title="`总控台数据拉取失败：${loadError}`"
    >
      <template #default>
        <el-button size="small" type="danger" plain @click="loadOverview">立即重试</el-button>
      </template>
    </el-alert>

    <!-- 加载骨架态 -->
    <el-skeleton v-if="loading && !overview.warehouses?.length" :rows="6" animated class="v3-skeleton" />

    <template v-else>
      <!-- 顶层 4 张核心经营结论卡（均挂同源 L1→L2→L3 下钻） -->
      <section class="v3-kpi-grid" aria-label="V3核心经营结论卡">
        <article
          v-for="card in summarySpecs"
          :key="card.key"
          class="v3-kpi-card"
          :data-testid="`kpi-${card.key}`"
        >
          <div class="v3-kpi-head">
            <h2 class="v3-kpi-title">{{ card.title }}</h2>
            <button
              type="button"
              class="v3-drill-btn"
              :data-testid="`drill-${card.key}`"
              @click="openSpec(card)"
            >
              下钻 ›
            </button>
          </div>
          <div class="v3-kpi-body">
            <span class="v3-kpi-val">{{ card.primaryText }}</span>
            <el-tag :type="card.badgeType" size="small" effect="light">{{ card.badgeText }}</el-tag>
          </div>
          <p class="v3-kpi-foot">{{ card.footText }}</p>
        </article>
      </section>

      <!-- 5 大业务模块页签 -->
      <el-tabs v-model="activeTab" class="v3-tabs" data-testid="v3-main-tabs">
        <!-- Tab 1: 云仓 S/A/B/C 服务分调度与防切单 -->
        <el-tab-pane label="① 云仓S/A/B/C调度与防切单" name="warehouse">
          <div class="v3-panel">
            <div class="v3-panel-head">
              <div>
                <h3 class="v3-panel-title">全国加盟云仓动态服务分（S_wh）与流量阀门矩阵</h3>
                <p class="v3-panel-note">每月 1 日按 24h 揽收(35) + 万单理赔(30) + ERP 心跳(20) + P0 核价客诉(15) 自动洗牌；点击服务分可下钻四维物证</p>
              </div>
            </div>

            <el-empty v-if="!overview.warehouses?.length" description="当前账期暂无已入驻云仓服务分记录" />

            <div v-else class="v3-wh-grid">
              <div v-for="wh in overview.warehouses" :key="wh.warehouseId" class="v3-wh-card" :data-testid="`wh-card-${wh.warehouseId}`">
                <div class="v3-wh-top">
                  <div>
                    <div class="v3-wh-name">{{ wh.warehouseName }}</div>
                    <div class="v3-wh-tags">{{ wh.tags }}</div>
                  </div>
                  <el-tag :type="tierTagType(wh.tierGrade)" effect="dark" size="small">
                    {{ wh.tierGrade || '待评分' }}<template v-if="wh.dispatchWeight != null"> · {{ wh.dispatchWeight }}x 派单</template>
                  </el-tag>
                </div>
                <div class="v3-wh-metrics">
                  <div>
                    <span class="v3-m-label">月度综合服务分</span>
                    <button
                      type="button"
                      class="v3-score-link"
                      :data-testid="`wh-drill-${wh.warehouseId}`"
                      @click="openWarehouseDrilldown(wh)"
                    >
                      {{ wh.totalScore == null ? '待评分' : fmtMoney(wh.totalScore) + ' 分' }} · 下钻 ›
                    </button>
                  </div>
                  <div>
                    <span class="v3-m-label">标准底价快照</span>
                    <span class="v3-m-val">{{ wh.stdPrice == null ? '—' : '¥' + fmtMoney(wh.stdPrice) + ' / 标单' }}</span>
                  </div>
                  <div>
                    <span class="v3-m-label">在押履约保证金</span>
                    <span class="v3-m-val">{{ wh.depositBalance == null ? '未建档' : '¥' + fmtMoney(wh.depositBalance) }}</span>
                  </div>
                </div>
                <div class="v3-wh-actions">
                  <span v-if="wh.triggerSwitch15d" class="v3-warn-chip">触发 15 天无损换仓保护</span>
                  <span v-else-if="wh.freezeNewLeads" class="v3-warn-chip v3-warn-chip--amber">新商机冻结整改中</span>
                  <span v-else class="v3-ok-chip">优先承接全国增量商机</span>
                  <div class="v3-btn-group">
                    <el-button
                      v-if="wh.triggerSwitch15d"
                      size="small"
                      type="danger"
                      plain
                      data-testid="btn-open-poach-modal"
                      @click="openPoachModal(wh)"
                    >
                      私接违约 50:50 罚没
                    </el-button>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 2: 100% 平台主签与全国一单多仓组网 -->
        <el-tab-pane label="② 100%平台主签与全国多仓组网" name="multiwh">
          <div class="v3-panel">
            <div class="v3-panel-head">
              <div>
                <h3 class="v3-panel-title">1 份平台主合同 · 全国 N 家分仓合并 5,000 单累进与免重签扩仓</h3>
                <p class="v3-panel-note">废除客户直签云仓风险：主合同统一由园区平台签署并共享 1 份履约保证金；追加外地分仓无需重签主合同，原招商团队自动延续计提</p>
              </div>
              <el-button type="primary" size="small" data-testid="btn-open-subwh-modal" @click="openSubWhModal">
                + 免重签追加全国分仓
              </el-button>
            </div>

            <div v-if="overview.masterContractDemo" class="v3-contract-box">
              <div class="v3-contract-meta">
                <span><b>主合同号：</b>{{ overview.masterContractDemo.contractNo }}</span>
                <span><b>签约货主：</b>{{ overview.masterContractDemo.customerName }}</span>
                <span><b>结算模式：</b>平台主签统收统付（SETTLE_PARK）</span>
                <span><b>一笔共享保证金：</b>¥{{ fmtMoney(overview.masterContractDemo.sharedDeposit) }}</span>
              </div>

              <!-- 纯配置/分仓事实表：严格遵守反向铁律，不在纯事实列表行乱挂下钻按钮 -->
              <el-table :data="subWarehouseRows" border size="small" class="v3-pure-table" data-testid="subwh-pure-table">
                <el-table-column prop="whLabel" label="承接履约分仓（全国云仓网络）" min-width="200" />
                <el-table-column prop="orders" label="当日折算有效标单" width="150" />
                <el-table-column prop="sharePct" label="单量分摊占比" width="130" />
                <el-table-column prop="allocatedPool1" label="合并累进后分摊池一" width="160" />
                <el-table-column prop="statusText" label="协议状态" min-width="160" />
              </el-table>

              <div class="v3-conservation-strip">
                <div>
                  <b>当前主合同多仓日汇总全链路分位守恒：</b>
                  客户总付 <b>¥{{ fmtMoney(overview.masterContractDemo.dailySplit?.contractGross) }}</b> =
                  云仓实得 ¥{{ fmtMoney(overview.masterContractDemo.dailySplit?.warehouseTotalPay) }} +
                  池一 ¥{{ fmtMoney(overview.masterContractDemo.dailySplit?.pool1Total) }} +
                  池二(75%Δ) ¥{{ fmtMoney(Number(overview.masterContractDemo.dailySplit?.pool2Total || 0) * 0.75) }}
                </div>
                <button type="button" class="v3-drill-btn" @click="openSpec(summarySpecs[2])">查看分位守恒物证 ›</button>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 3: 双轨团队协同与 2% 归口管家台 -->
        <el-tab-pane label="③ 双轨团队与2%归口管家台" name="dualtrack">
          <div class="v3-panel">
            <div class="v3-panel-head">
              <div>
                <h3 class="v3-panel-title">三大角色序列职责边界、8 种项目协同形态与外部 P4 内部归口管家制</h3>
                <p class="v3-panel-note">任何外部 P4 机构须绑定 1 名内部自聘 M 或 D 归口管家；2% 管家津贴由原平台 15% 内部切出，外部团队 70% / 65% 分毫未动</p>
              </div>
            </div>
            <div class="v3-track-grid">
              <div class="v3-track-card">
                <h4>驻仓履约经理 P0（全国云仓侧）</h4>
                <p>池一恒定 <b>15%</b> + 池二护价奖 <b>5%Δ</b>（公海商机亦不折半）。负责 2h 脱敏核价、现场扫码核销电子带看码、入仓交接与日常异常响应。</p>
              </div>
              <div class="v3-track-card">
                <h4>外部招商业务 P1 ~ P4（社会化轻创侧）</h4>
                <p>按单项目角色协议共享池一 <b>70%</b>（新立 P4 享单层 8% 孵化期时为 <b>65%</b>）+ 池二 <b>50%Δ</b>；支持 8 种组队形态，出客源者拿 55%~80% 大头。</p>
              </div>
              <div class="v3-track-card">
                <h4>园区自聘直营 D1~D5 / M1~M5（铁军与管家侧）</h4>
                <p>承接系统投流单(20%)、自主地推货主(40%)、直带散客 P1(池一 8%+49% / 池二 10%Δ+35%Δ)及归口服务外部 P4(拿 <b>2% + 2%Δ</b> 管家津贴)。</p>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 4: 直营零底薪 S1~S6 动作计件与知人算薪网关 -->
        <el-tab-pane label="④ 直营过程督导与知人算薪网关" name="directhr">
          <div class="v3-panel">
            <div class="v3-panel-head">
              <div>
                <h3 class="v3-panel-title">直营 D/M 零底薪 S1~S6 动作计件 + 最低工资托底 + 双池提成与知人 HR 同步</h3>
                <p class="v3-panel-note">小单先行(3/7/12/8/70元)· S6首月真实发货定级补差 · M 48h审核享10%~15%督导津贴 · 2日15%抽查一票否决 · 5日锁单推送知人</p>
              </div>
              <el-button size="small" type="primary" plain data-testid="btn-go-zhiren-outbox" @click="router.push('/crm/marketing/v3-direct-kpi')">
                前往直营督导与知人 Outbox ›
              </el-button>
            </div>

            <div class="v3-role-compare">
              <div class="v3-role-box" v-if="overview.directStaffSample">
                <div class="v3-role-head">
                  <div>
                    <span class="v3-role-tag">自聘业务 D</span>
                    <b>{{ overview.directStaffSample.empName }}（{{ overview.directStaffSample.payroll?.gradeCode }} · 工号 {{ overview.directStaffSample.zhirenEmpNo }}）</b>
                  </div>
                  <button type="button" class="v3-drill-btn" data-testid="drill-direct-d" @click="openDirectDrilldown('D')">
                    动作计件与双池下钻 ›
                  </button>
                </div>
                <p class="v3-role-line">
                  劳动法最低工资托底 <b>¥{{ fmtMoney(overview.directStaffSample.payroll?.basePay) }}</b> ·
                  S1~S6 动作计件实发 <b>¥{{ fmtMoney(overview.directStaffSample.payroll?.processKpiPay) }}</b> +
                  已回款池一/池二绩效 <b>¥{{ fmtMoney(Number(overview.directStaffSample.payroll?.paidPool1Commission || 0) + Number(overview.directStaffSample.payroll?.paidPool2Commission || 0)) }}</b> =
                  当期实发 <b>¥{{ fmtMoney(overview.directStaffSample.payroll?.totalPayableNow) }}</b>
                  （未回款暂挂 ¥{{ fmtMoney(overview.directStaffSample.payroll?.unpaidHoldCommission) }}）
                </p>
              </div>

              <div class="v3-role-box" v-if="overview.directManagerSample">
                <div class="v3-role-head">
                  <div>
                    <span class="v3-role-tag v3-role-tag--mgr">自聘经理 M</span>
                    <b>{{ overview.directManagerSample.empName }}（{{ overview.directManagerSample.payroll?.gradeCode }} · 工号 {{ overview.directManagerSample.zhirenEmpNo }}）</b>
                  </div>
                  <button type="button" class="v3-drill-btn" data-testid="drill-direct-m" @click="openDirectDrilldown('M')">
                    督导津贴与双池下钻 ›
                  </button>
                </div>
                <p class="v3-role-line">
                  劳动法最低工资托底 <b>¥{{ fmtMoney(overview.directManagerSample.payroll?.basePay) }}</b> ·
                  个人计件与 10%~15% 督导津贴 <b>¥{{ fmtMoney(overview.directManagerSample.payroll?.processKpiPay) }}</b> +
                  团队与归口绩效 <b>¥{{ fmtMoney(Number(overview.directManagerSample.payroll?.paidPool1Commission || 0) + Number(overview.directManagerSample.payroll?.paidPool2Commission || 0)) }}</b> =
                  当期实发 <b>¥{{ fmtMoney(overview.directManagerSample.payroll?.totalPayableNow) }}</b>
                </p>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 5: 1~30 号双线结算总日历与实收穿透/负向冲红 -->
        <el-tab-pane label="⑤ 1~30号总日历与实收穿透/冲红" name="calendar">
          <div class="v3-panel">
            <h3 class="v3-panel-title">每月 1 号 ~ 30 号「业务结算线 + 人事算薪线」双线咬合总日历（纯时点事实表）</h3>
            <el-table :data="calendarRows" border size="small" class="v3-pure-table">
              <el-table-column prop="dayNode" label="月度时点" width="130" />
              <el-table-column prop="bizLine" label="业务对账与外部服务费线" min-width="240" />
              <el-table-column prop="hrLine" label="自聘考核与知人算薪线" min-width="240" />
              <el-table-column prop="guardRule" label="风控底线（零垫资 / 防锁死）" min-width="200" />
            </el-table>
          </div>
        </el-tab-pane>
      </el-tabs>
    </template>

    <!-- 弹窗 1：存量主合同免重签追加全国分仓 -->
    <el-dialog v-model="subWhDialog.visible" title="存量主合同免重签追加启用全国分仓" width="480px">
      <el-form label-position="top" size="small">
        <el-form-item label="主合同 ID">
          <el-input-number v-model="subWhDialog.contractId" :min="1" :controls="false" style="width: 100%" placeholder="请输入已生效平台主合同 ID" />
        </el-form-item>
        <el-form-item label="目标承接云仓">
          <el-select v-model="subWhDialog.warehouseId" style="width: 100%" placeholder="请选择当前园区已入驻云仓">
            <el-option
              v-for="wh in overview.warehouses"
              :key="wh.warehouseId"
              :label="`${wh.warehouseName}（${wh.tierGrade || '待评分'}级）`"
              :value="wh.warehouseId"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="驻仓客户经理 ID">
          <el-input-number v-model="subWhDialog.p0PromoterId" :min="1" :controls="false" style="width: 100%" />
        </el-form-item>
        <el-form-item label="分仓核定标准价快照 P_std（元/标单）">
          <el-input v-model="subWhDialog.stdPrice" placeholder="如 2.50" />
        </el-form-item>
        <el-form-item label="对客执行成交单价 P_deal（元/标单，低于底价+业务池将触发负毛利硬拦截）">
          <el-input v-model="subWhDialog.dealPrice" placeholder="如 2.90" />
        </el-form-item>
        <el-form-item label="云仓备案底价（元/标单）">
          <el-input v-model="subWhDialog.whCostFloor" placeholder="请输入云仓备案底价" />
        </el-form-item>
      </el-form>
      <div v-if="subWhDialog.resultMsg" class="v3-modal-feedback" data-testid="subwh-submit-feedback">
        {{ subWhDialog.resultMsg }}
      </div>
      <template #footer>
        <el-button size="small" @click="subWhDialog.visible = false">关闭</el-button>
        <el-button size="small" type="primary" data-testid="btn-confirm-subwh" @click="submitAddSubWarehouse">
          校验毛利并立即启用分仓
        </el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 2：异地云仓私接切单 100% 保证金 50:50 罚没裁决 -->
    <el-dialog v-model="poachDialog.visible" title="云仓 180 天保护期内私接违约重罚裁决" width="480px">
      <p class="v3-modal-desc">
        目标云仓：<b>{{ poachDialog.warehouseName }}</b> · 当前在押保证金：<b>¥{{ fmtMoney(poachDialog.depositBalance) }}</b>。
        按平台 180 天防切单违约处置规则：查实绕平台私签，100% 罚没保证金，<b>50% 直接赔付原报备业务员</b>，<b>50% 划入平台风控池</b>，存量客户立即启动紧急无损换仓。
      </p>
      <el-form v-if="!poachDialog.result" label-position="top" size="small">
        <el-form-item label="查实私接的询价单号（须仍在 180 天保护期内，且尚未裁决）">
          <el-input-number v-model="poachDialog.inquiryId" :min="1" :controls="false" style="width: 100%" />
        </el-form-item>
      </el-form>
      <div v-if="poachDialog.error" class="v3-modal-feedback v3-modal-feedback--danger">{{ poachDialog.error }}</div>
      <div v-if="poachDialog.result" class="v3-modal-feedback v3-modal-feedback--danger" data-testid="poach-penalty-result">
        已生成罚没裁决单：罚没总额 ¥{{ fmtMoney(poachDialog.result.forfeitedDeposit) }} →
        直赔业务员 <b>¥{{ fmtMoney(poachDialog.result.promoterCompensation50Pct) }}</b> +
        平台风控池 <b>¥{{ fmtMoney(poachDialog.result.platformRiskPool50Pct) }}</b>（换仓模式：{{ poachDialog.result.switchModeForExistingClients }}）
      </div>
      <template #footer>
        <el-button size="small" @click="poachDialog.visible = false">关闭</el-button>
        <el-button size="small" type="danger" data-testid="btn-confirm-poach" @click="submitPoachPenalty">
          执行 50:50 保证金划扣与拉黑
        </el-button>
      </template>
    </el-dialog>

    <!-- 统一右侧三层下钻抽屉（L1 结论 → L2 判据论证 → L3 五要素物证） -->
    <el-drawer
      v-model="drawer.visible"
      :title="drawer.spec?.title || '三层下钻论证与物证'"
      :size="drawerSize"
      append-to-body
      data-testid="v3-drilldown-drawer"
    >
      <div v-if="drawer.spec" class="v3-drawer-body">
        <div class="v3-l1-summary">
          <div class="v3-l1-top">
            <span class="v3-l1-val">{{ drawer.spec.primaryText }}</span>
            <el-tag :type="drawer.spec.badgeType" size="small">{{ drawer.spec.badgeText }}</el-tag>
          </div>
          <div class="v3-engine-badge" data-testid="v3-transparency-badge">
            透明度标识：{{ drawer.spec.engineBadge }}
          </div>
          <p class="v3-l2-question"><b>核心问题：</b>{{ drawer.spec.question }}</p>
          <p class="v3-l2-logic"><b>判定口径（L2）：</b>{{ drawer.spec.logicNote }}</p>
        </div>

        <div class="v3-l2-list">
          <div v-for="row in drawer.spec.rows" :key="row.key" class="v3-l2-item">
            <button
              type="button"
              class="v3-l2-header"
              :aria-expanded="expandedKeys.includes(row.key)"
              @click="toggleRow(row.key)"
            >
              <div>
                <div class="v3-l2-label">{{ row.label }}</div>
                <div class="v3-l2-verdict">{{ row.verdict }}</div>
              </div>
              <div class="v3-l2-right">
                <b class="v3-l2-val">{{ row.value }}</b>
                <span class="v3-l2-arrow">{{ expandedKeys.includes(row.key) ? '收起 L3 ▴' : '展开 L3 物证 ▾' }}</span>
              </div>
            </button>

            <div v-if="expandedKeys.includes(row.key)" class="v3-l3-box" :data-testid="`l3-${row.key}`">
              <div class="v3-l3-field">
                <span class="v3-l3-tag">① 原始接口返回快照</span>
                <pre class="v3-l3-pre">{{ row.evidence.raw }}</pre>
              </div>
              <div class="v3-l3-field">
                <span class="v3-l3-tag">② 数据来源表与实时抓取说明</span>
                <div>{{ row.evidence.source }}</div>
              </div>
              <div class="v3-l3-field">
                <span class="v3-l3-tag">③ 带真实参数的计算公式</span>
                <div class="v3-l3-formula">{{ row.evidence.formula }}</div>
              </div>
              <div class="v3-l3-field">
                <span class="v3-l3-tag">④ 算法/AI 透明度声明</span>
                <div>{{ row.evidence.transparency }}</div>
              </div>
              <div v-if="row.evidence.to" class="v3-l3-field">
                <span class="v3-l3-tag">⑤ 站内业务台账深链</span>
                <el-button size="small" type="primary" plain @click="navigateLedger(row.evidence.to)">
                  {{ row.evidence.linkLabel }} ›
                </el-button>
              </div>
            </div>
          </div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, onBeforeUnmount } from 'vue'
import { useRouter } from 'vue-router'
import { useProjectStore } from '@/stores/project'
import { marketingV3Api } from '@/api/marketingV3'
import {
  fmtMoney,
  buildV3SummaryDrilldownSpecs,
  buildWarehouseSingleDrilldown,
  buildDirectKpiDrilldownSpec
} from './v3DispatchDrilldown'

const router = useRouter()
const project = useProjectStore()
const evalMonth = ref(new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit' }).format(new Date()))
const activeTab = ref('warehouse')
const loading = ref(false)
const loadError = ref('')
const overview = reactive({
  evalMonth: '2026-11',
  hrProvider: 'local',
  warehouses: [],
  masterContractDemo: null,
  directStaffSample: null,
  directManagerSample: null,
  summaryCards: {}
})

const isMobileViewport = ref(typeof window !== 'undefined' ? window.innerWidth <= 768 : false)
const drawerSize = computed(() => (isMobileViewport.value ? '94%' : '540px'))

function syncViewport() {
  if (typeof window !== 'undefined') isMobileViewport.value = window.innerWidth <= 768
}

const summarySpecs = computed(() => buildV3SummaryDrilldownSpecs(overview))

const subWarehouseRows = computed(() => {
  const demo = overview.masterContractDemo
  if (!demo || !demo.subWarehouseOrders) return []
  const ordersMap = demo.subWarehouseOrders || {}
  const allocMap = demo.subWarehousePool1Allocated || {}
  const whNameById = Object.fromEntries(
    (overview.warehouses || []).map(w => [String(w.warehouseId), `${w.warehouseName}（${w.tierGrade || '待评分'}级）`])
  )
  const total = Object.values(ordersMap).reduce((a, b) => a + Number(b || 0), 0) || 1
  return Object.keys(ordersMap).map(id => {
    const cnt = Number(ordersMap[id] || 0)
    return {
      whLabel: whNameById[String(id)] || `全国联网分仓 #${id}`,
      orders: `${cnt.toLocaleString('zh-CN')} 标单`,
      sharePct: `${((cnt / total) * 100).toFixed(2)}%`,
      allocatedPool1: `¥${fmtMoney(allocMap[id])}`,
      statusText: '主合同免重签 · 锁死快照生效中'
    }
  })
})

const calendarRows = [
  {
    dayNode: '每月 1 日',
    bizLine: '拉取上月有效出库单生成对账初稿；重算全国云仓 S/A/B/C 服务分',
    hrLine: '汇总上月直营 S1~S6 动作计件明细与 90 天三要素去重记录',
    guardRule: 'C 级仓自动冻结新商机并启动 15 天平滑换仓'
  },
  {
    dayNode: '每月 2~5 日',
    bizLine: '核对云仓出库与对账争议清单',
    hrLine: '2 日抽取 15% 运营电话抽查池；5 日 24:00 锁单汇总最低工资托底并入队知人算薪',
    guardRule: '抽查查实造假触发整月动作费归零 + 审批 M 2 倍倒扣'
  },
  {
    dayNode: '每月 8 日 24:00',
    bizLine: '合同级异议自动分流：无异议主合同锁单放行，异议单独立挂起复核',
    hrLine: '确认直营 S6 首月发货满 30 天客户定级补差清单',
    guardRule: '单户退件争议绝不连坐阻塞全批无异议合同'
  },
  {
    dayNode: '每月 15~16 日',
    bizLine: '15 日 24:00 穿透核验货主实收回款；16 日仅对 CUSTOMER_PAID 解冻拓展池',
    hrLine: '生成直营动作计件与实收双池合算工资单（未回款部分记 HOLD_UNPAID 暂挂，法定最低工资托底保障）',
    guardRule: '平台 100% 零垫资；跨月退费一律走负向冲红抵扣下月池'
  },
  {
    dayNode: '每月 25~30 日',
    bizLine: '外部 P0~P4 凭合规票据发放业务服务费；平台向云仓结清差额履约款',
    hrLine: '集团知人系统随当月工资条合并计发个税社保（零外部双重打款）',
    guardRule: '内部员工严禁重复申领外部劳务结算'
  }
]

const drawer = reactive({ visible: false, spec: null })
const expandedKeys = ref([])

function openSpec(spec) {
  if (!spec) return
  drawer.spec = spec
  drawer.visible = true
  expandedKeys.value = spec.rows?.[0] ? [spec.rows[0].key] : []
}

function openWarehouseDrilldown(wh) {
  openSpec(buildWarehouseSingleDrilldown(wh, evalMonth.value))
}

function openDirectDrilldown(roleType) {
  const sample = roleType === 'M' ? overview.directManagerSample : overview.directStaffSample
  openSpec(buildDirectKpiDrilldownSpec(sample || {}, roleType, evalMonth.value))
}

function toggleRow(key) {
  const idx = expandedKeys.value.indexOf(key)
  if (idx >= 0) expandedKeys.value.splice(idx, 1)
  else expandedKeys.value.push(key)
}

function navigateLedger(target) {
  drawer.visible = false
  router.push(target)
}

function tierTagType(tier) {
  if (tier === 'S') return 'success'
  if (tier === 'A') return 'primary'
  if (tier === 'B') return 'warning'
  return 'danger'
}

const subWhDialog = reactive({
  visible: false,
  contractId: null,
  warehouseId: null,
  p0PromoterId: null,
  stdPrice: '',
  dealPrice: '',
  whCostFloor: '',
  resultMsg: ''
})

function openSubWhModal() {
  subWhDialog.resultMsg = ''
  if (!subWhDialog.contractId && overview.masterContractDemo?.contractId) {
    subWhDialog.contractId = overview.masterContractDemo.contractId
  }
  if (!subWhDialog.warehouseId && overview.warehouses?.length) {
    subWhDialog.warehouseId = overview.warehouses[0].warehouseId
  }
  subWhDialog.visible = true
}

async function submitAddSubWarehouse() {
  subWhDialog.resultMsg = ''
  if (!subWhDialog.contractId) {
    subWhDialog.resultMsg = '请填写主合同 ID'
    return
  }
  if (!subWhDialog.warehouseId) {
    subWhDialog.resultMsg = '请选择目标承接云仓'
    return
  }
  if (!subWhDialog.p0PromoterId) {
    subWhDialog.resultMsg = '请填写驻仓客户经理 ID'
    return
  }
  if (!subWhDialog.stdPrice || !subWhDialog.dealPrice || !subWhDialog.whCostFloor) {
    subWhDialog.resultMsg = '请完整填写标准价、成交单价与云仓备案底价'
    return
  }
  try {
    const res = await marketingV3Api.addSubWarehouse({
      contractId: subWhDialog.contractId,
      warehouseId: subWhDialog.warehouseId,
      p0PromoterId: subWhDialog.p0PromoterId,
      stdPrice: subWhDialog.stdPrice,
      dealPrice: subWhDialog.dealPrice,
      whCostFloor: subWhDialog.whCostFloor
    })
    const payload = res?.data || res || {}
    subWhDialog.resultMsg = `启用成功：分仓 #${payload.warehouseId} 已锁死标准价 ¥${payload.stdPriceSnapshotLocked}，免重签主合同且自动继承原招商团队！`
  } catch (err) {
    subWhDialog.resultMsg = `风控拦截：${err?.message || '成交价低于云仓底价与业务池之和'}`
  }
}

const poachDialog = reactive({
  visible: false,
  warehouseId: null,
  warehouseName: '',
  depositBalance: null,
  inquiryId: null,
  error: '',
  result: null
})

function openPoachModal(wh) {
  poachDialog.warehouseId = wh.warehouseId
  poachDialog.warehouseName = wh.warehouseName
  poachDialog.depositBalance = wh.depositBalance
  poachDialog.inquiryId = null
  poachDialog.error = ''
  poachDialog.result = null
  poachDialog.visible = true
}

async function submitPoachPenalty() {
  poachDialog.error = ''
  poachDialog.result = null
  // 罚没金额只按库内保证金余额裁决，由服务端计算；界面只指明云仓与查实私接的询价单
  if (!poachDialog.inquiryId) {
    poachDialog.error = '请填写查实私接的询价单号'
    return
  }
  try {
    const res = await marketingV3Api.executePoachPenalty({
      warehouseId: poachDialog.warehouseId,
      inquiryId: poachDialog.inquiryId,
      reason: '全国调度总控裁决：180 天保护期内私接切单'
    })
    poachDialog.result = res?.data || res
  } catch (err) {
    poachDialog.error = err?.message || '裁决未执行'
  }
}

async function loadOverview() {
  if (!project.currentProjectId) {
    loadError.value = '请先选择园区'
    return
  }
  loading.value = true
  loadError.value = ''
  try {
    const res = await marketingV3Api.overview(evalMonth.value, project.currentProjectId)
    const data = res?.data || res || {}
    Object.assign(overview, data)
  } catch (err) {
    loadError.value = err?.message || '网络异常，请检查后端服务状态'
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  if (typeof window !== 'undefined') window.addEventListener('resize', syncViewport)
  loadOverview()
})

onBeforeUnmount(() => {
  if (typeof window !== 'undefined') window.removeEventListener('resize', syncViewport)
})
</script>

<style scoped>
.v3-dispatch-hub { display: flex; flex-direction: column; gap: 16px; }
.v3-hero {
  background: linear-gradient(135deg, #0f172a 0%, #1e3a5f 100%);
  color: #fff;
  border-radius: 12px;
  padding: 20px 24px;
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  flex-wrap: wrap;
}
.v3-badge-row { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 8px; }
.v3-pill {
  font-size: 12px;
  padding: 2px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.14);
  color: #e2e8f0;
}
.v3-pill--gold { background: #f59e0b; color: #0f172a; font-weight: 700; }
.v3-title { margin: 0 0 6px; font-size: 20px; font-weight: 700; }
.v3-sub { margin: 0; font-size: 13px; color: #cbd5e1; line-height: 1.5; }
.v3-hero-actions { display: flex; gap: 8px; align-items: center; }

.v3-kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
.v3-kpi-card {
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.v3-kpi-head { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.v3-kpi-title { margin: 0; font-size: 13px; font-weight: 600; color: #334155; }
.v3-kpi-body { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
.v3-kpi-val { font-size: 22px; font-weight: 700; color: #0f172a; }
.v3-kpi-foot { margin: 0; font-size: 12px; color: #64748b; line-height: 1.45; }

.v3-drill-btn, .v3-score-link {
  border: 1px solid #cbd5e1;
  background: #f8fafc;
  color: #1d4ed8;
  border-radius: 6px;
  padding: 3px 9px;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}
.v3-drill-btn:hover, .v3-score-link:hover { background: #eff6ff; border-color: #93c5fd; }

.v3-panel {
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 16px;
}
.v3-panel-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 14px;
  flex-wrap: wrap;
}
.v3-panel-title { margin: 0 0 4px; font-size: 15px; font-weight: 700; color: #0f172a; }
.v3-panel-note { margin: 0; font-size: 12px; color: #64748b; }

.v3-wh-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.v3-wh-card { border: 1px solid #e2e8f0; border-radius: 10px; padding: 14px; background: #fcfdff; }
.v3-wh-top { display: flex; justify-content: space-between; align-items: flex-start; gap: 8px; margin-bottom: 10px; }
.v3-wh-name { font-weight: 700; font-size: 14px; color: #0f172a; }
.v3-wh-tags { font-size: 12px; color: #64748b; margin-top: 2px; }
.v3-wh-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  padding: 10px 0;
  border-top: 1px dashed #e2e8f0;
  border-bottom: 1px dashed #e2e8f0;
}
.v3-m-label { display: block; font-size: 11px; color: #64748b; margin-bottom: 4px; }
.v3-m-val { font-size: 13px; font-weight: 600; color: #1e293b; }
.v3-wh-actions { display: flex; justify-content: space-between; align-items: center; margin-top: 10px; gap: 8px; flex-wrap: wrap; }
.v3-ok-chip { font-size: 12px; color: #15803d; font-weight: 600; }
.v3-warn-chip { font-size: 12px; color: #b91c1c; font-weight: 600; }
.v3-warn-chip--amber { color: #b45309; }

.v3-contract-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  padding: 10px 14px;
  background: #f8fafc;
  border-radius: 8px;
  font-size: 13px;
  margin-bottom: 12px;
}
.v3-conservation-strip {
  margin-top: 12px;
  padding: 12px 14px;
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  border-radius: 8px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  font-size: 13px;
}
.v3-track-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.v3-track-card { border: 1px solid #e2e8f0; border-radius: 8px; padding: 14px; background: #f8fafc; }
.v3-track-card h4 { margin: 0 0 8px; font-size: 14px; color: #0f172a; }
.v3-track-card p { margin: 0; font-size: 13px; color: #475569; line-height: 1.55; }

.v3-role-compare { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.v3-role-box { border: 1px solid #e2e8f0; border-radius: 8px; padding: 14px; }
.v3-role-head { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 8px; }
.v3-role-tag { background: #dbeafe; color: #1e40af; font-size: 11px; font-weight: 700; padding: 2px 8px; border-radius: 4px; margin-right: 6px; }
.v3-role-tag--mgr { background: #fef3c7; color: #92400e; }
.v3-role-line { margin: 0; font-size: 13px; color: #334155; line-height: 1.6; }
.v3-sync-banner { margin-bottom: 12px; padding: 10px 12px; background: #ecfdf5; border: 1px solid #86efac; border-radius: 8px; font-size: 13px; color: #14532d; }

.v3-modal-desc { font-size: 13px; line-height: 1.6; color: #334155; margin: 0 0 12px; }
.v3-modal-feedback { margin-top: 10px; padding: 10px; border-radius: 6px; background: #eff6ff; color: #1e3a8a; font-size: 12px; line-height: 1.5; }
.v3-modal-feedback--danger { background: #fef2f2; color: #991b1b; }

.v3-drawer-body { display: flex; flex-direction: column; gap: 14px; }
.v3-l1-summary { background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 12px; }
.v3-l1-top { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px; }
.v3-l1-val { font-size: 20px; font-weight: 700; color: #0f172a; }
.v3-engine-badge { display: inline-block; font-size: 11px; background: #e0e7ff; color: #3730a3; padding: 2px 8px; border-radius: 4px; margin-bottom: 8px; font-weight: 600; }
.v3-l2-question, .v3-l2-logic { margin: 4px 0; font-size: 12px; color: #475569; line-height: 1.5; }
.v3-l2-list { display: flex; flex-direction: column; gap: 10px; }
.v3-l2-item { border: 1px solid #e2e8f0; border-radius: 8px; overflow: hidden; }
.v3-l2-header {
  width: 100%;
  border: 0;
  background: #fff;
  padding: 10px 12px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  text-align: left;
  cursor: pointer;
  gap: 8px;
}
.v3-l2-label { font-size: 13px; font-weight: 600; color: #0f172a; }
.v3-l2-verdict { font-size: 12px; color: #64748b; margin-top: 2px; }
.v3-l2-right { text-align: right; flex-shrink: 0; }
.v3-l2-val { display: block; font-size: 14px; color: #1d4ed8; }
.v3-l2-arrow { font-size: 11px; color: #64748b; }
.v3-l3-box { background: #f8fafc; border-top: 1px solid #e2e8f0; padding: 10px 12px; display: flex; flex-direction: column; gap: 8px; font-size: 12px; }
.v3-l3-tag { display: block; font-weight: 700; color: #334155; margin-bottom: 2px; }
.v3-l3-pre { margin: 0; background: #0f172a; color: #e2e8f0; padding: 8px; border-radius: 6px; overflow-x: auto; font-size: 11px; }
.v3-l3-formula { font-family: monospace; background: #fffbeb; border: 1px solid #fde68a; padding: 6px 8px; border-radius: 4px; color: #92400e; }

@media (max-width: 960px) {
  .v3-kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .v3-wh-grid, .v3-track-grid, .v3-role-compare { grid-template-columns: 1fr; }
}
@media (max-width: 600px) {
  .v3-kpi-grid { grid-template-columns: 1fr; }
  .v3-wh-metrics { grid-template-columns: 1fr; }
}
</style>
