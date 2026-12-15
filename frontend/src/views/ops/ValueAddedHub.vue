<template>
  <div class="page-container vas-hub">
    <!-- 顶部栏：标题 + Tab 切换 + 快捷操作 -->
    <div class="hub-header">
      <div class="hub-title-area">
        <h2>园区增值看板</h2>
        <span class="hub-sub">多种经营与增值创收统一数据看板 · 支持自由扩展项目与外部独立系统月度汇总</span>
      </div>
      <div class="hub-actions">
        <el-radio-group v-model="activeTab" size="default">
          <el-radio-button value="dashboard">增值看板</el-radio-button>
          <el-radio-button value="sheet">月度填报</el-radio-button>
          <el-radio-button value="projects">项目目录（{{ projects.length }}）</el-radio-button>
        </el-radio-group>
        <el-button type="primary" plain @click="openProjectDialog(null)">
          <el-icon><Plus /></el-icon>新增增值项目
        </el-button>
        <el-button @click="onExportExcel" :loading="exporting">
          <el-icon><Download /></el-icon>导出 {{ selectedYear }} 汇总表
        </el-button>
      </div>
    </div>

    <!-- ==================== TAB 1：增值经营看板 ==================== -->
    <template v-if="activeTab === 'dashboard'">
      <div class="filter-bar">
        <el-form :inline="true" size="default">
          <el-form-item label="统计年度">
            <el-select v-model="selectedYear" style="width: 110px" @change="onYearChange">
              <el-option v-for="y in yearOptions" :key="y" :label="`${y}年`" :value="y" />
            </el-select>
          </el-form-item>
          <el-form-item label="统计月份">
            <el-select v-model="selectedMonth" clearable placeholder="全年累计" style="width: 130px" @change="loadDashboard">
              <el-option v-for="m in 12" :key="m" :label="`${selectedYear}年${m}月`" :value="`${selectedYear}-${String(m).padStart(2, '0')}`" />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button @click="loadDashboard" :loading="dashLoading">刷新看板</el-button>
          </el-form-item>
        </el-form>
      </div>

      <!-- KPI 卡片 -->
      <div class="kpi-grid" v-loading="dashLoading">
        <div class="kpi-card revenue">
          <div class="kpi-label">{{ scopeLabel }}总创收</div>
          <div class="kpi-value">¥{{ money(summary.totalRevenue) }}</div>
          <div class="kpi-meta" v-if="Number(summary.totalTarget || 0) > 0">
            年度目标 ¥{{ money(summary.totalTarget) }} · 达成率 <strong>{{ num(summary.targetRate) }}%</strong>
          </div>
          <div class="kpi-meta" v-else>可在「项目目录」设置各项目年度创收目标</div>
        </div>
        <div class="kpi-card cost">
          <div class="kpi-label">{{ scopeLabel }}总成本</div>
          <div class="kpi-value">¥{{ money(summary.totalCost) }}</div>
          <div class="kpi-meta">含外包支出、能耗成本与合作分成成本</div>
        </div>
        <div class="kpi-card profit">
          <div class="kpi-label">{{ scopeLabel }}净收益（毛利）</div>
          <div class="kpi-value">¥{{ money(summary.totalNetProfit) }}</div>
          <div class="kpi-meta">净利率 {{ profitMarginText }}</div>
        </div>
        <div class="kpi-card status">
          <div class="kpi-label">增值项目概况</div>
          <div class="kpi-value">{{ summary.activeCount }} <span class="kpi-unit">项在营</span></div>
          <div class="kpi-meta">
            <el-tag size="small" type="warning" effect="plain">空置待招 {{ summary.vacantCount }} 项</el-tag>
            <span v-if="summary.disabledCount" style="margin-left: 8px">停用 {{ summary.disabledCount }} 项</span>
          </div>
        </div>
      </div>

      <!-- 空置待招提醒条 -->
      <el-alert
        v-if="vacantProjects.length"
        type="warning"
        :closable="false"
        show-icon
        style="margin-bottom: 14px"
      >
        <template #title>
          当前有 <strong>{{ vacantProjects.length }}</strong> 项空置待招增值资源：
          <el-tag
            v-for="vp in vacantProjects"
            :key="vp.id"
            size="small"
            type="warning"
            effect="light"
            style="margin-left: 6px; cursor: pointer"
            @click="openProjectDialog(vp)"
          >{{ vp.name }}</el-tag>
          <span style="margin-left: 8px; font-weight: 400; font-size: 12px">（点击标签可更新招商状态与合作方）</span>
        </template>
      </el-alert>

      <!-- 图表区：月度趋势 + 项目占比 -->
      <div class="chart-row">
        <div class="chart-card wide">
          <div class="card-head">
            <span>{{ selectedYear }} 年月度创收与净收益趋势</span>
            <span class="card-tip">数据汇总自各外部独立系统月报及水电光伏差价</span>
          </div>
          <div ref="trendChartEl" class="chart-box" />
        </div>
        <div class="chart-card">
          <div class="card-head">
            <span>{{ scopeLabel }}各项目创收占比</span>
          </div>
          <div ref="pieChartEl" class="chart-box" />
        </div>
      </div>

      <!-- 各项目创收排行与明细表（每项均可展开填写对应合同与月度收入） -->
      <div class="table-card">
        <div class="card-head" style="margin-bottom: 10px">
          <span>{{ scopeLabel }}各增值项目创收明细（点击行首箭头或「展开填报」，可直接填写该事项的合同信息与月度收入）</span>
          <el-button type="primary" link @click="activeTab = 'sheet'">批量月度填报 →</el-button>
        </div>
        <el-table
          ref="dashTableRef"
          :data="projectBreakdown"
          row-key="projectId"
          border
          size="small"
          v-loading="dashLoading"
          show-summary
          :summary-method="dashSummary"
          @expand-change="onExpandRow"
        >
          <el-table-column type="expand" width="44">
            <template #default="{ row }">
              <div class="expand-panel" v-if="expandStates[row.projectId]">
                <!-- 上半区：对应合同信息 -->
                <div class="expand-section">
                  <div class="expand-sec-head">
                    <span>📄 对应合同信息 — {{ row.name }}</span>
                    <el-button
                      type="primary"
                      size="small"
                      :loading="expandStates[row.projectId].savingContract"
                      @click="saveExpandedContract(row)"
                    >保存合同信息</el-button>
                  </div>
                  <el-form :model="expandStates[row.projectId].contract" label-width="88px" size="small">
                    <el-row :gutter="12">
                      <el-col :span="6">
                        <el-form-item label="合作方/系统">
                          <el-input v-model="expandStates[row.projectId].contract.partnerName" placeholder="合作方或承租方名称" />
                        </el-form-item>
                      </el-col>
                      <el-col :span="6">
                        <el-form-item label="合同编号">
                          <el-input v-model="expandStates[row.projectId].contract.contractNo" placeholder="如 HT-2026-01" />
                        </el-form-item>
                      </el-col>
                      <el-col :span="6">
                        <el-form-item label="合同开始日">
                          <el-date-picker v-model="expandStates[row.projectId].contract.contractStart" type="date" value-format="YYYY-MM-DD" placeholder="开始日期" style="width: 100%" />
                        </el-form-item>
                      </el-col>
                      <el-col :span="6">
                        <el-form-item label="合同结束日">
                          <el-date-picker v-model="expandStates[row.projectId].contract.contractEnd" type="date" value-format="YYYY-MM-DD" placeholder="结束日期" style="width: 100%" />
                        </el-form-item>
                      </el-col>
                      <el-col :span="6">
                        <el-form-item label="合同金额(元)">
                          <el-input-number v-model="expandStates[row.projectId].contract.contractAmount" :min="0" :precision="2" :controls="false" placeholder="选填" style="width: 100%" />
                        </el-form-item>
                      </el-col>
                      <el-col :span="6">
                        <el-form-item label="收费/分成">
                          <el-input v-model="expandStates[row.projectId].contract.billingTerms" placeholder="如：月租5000元 / 流水30%分成" />
                        </el-form-item>
                      </el-col>
                      <el-col :span="6">
                        <el-form-item label="联系人">
                          <el-input v-model="expandStates[row.projectId].contract.contactName" placeholder="对方联系人" />
                        </el-form-item>
                      </el-col>
                      <el-col :span="6">
                        <el-form-item label="联系电话">
                          <el-input v-model="expandStates[row.projectId].contract.contactPhone" placeholder="联系电话" />
                        </el-form-item>
                      </el-col>
                      <el-col :span="6">
                        <el-form-item label="经营状态">
                          <el-select v-model="expandStates[row.projectId].contract.opStatus" style="width: 100%">
                            <el-option label="在营" value="ACTIVE" />
                            <el-option label="空置待招" value="VACANT" />
                            <el-option label="停用" value="DISABLED" />
                          </el-select>
                        </el-form-item>
                      </el-col>
                      <el-col :span="18">
                        <el-form-item label="合同备注">
                          <el-input v-model="expandStates[row.projectId].contract.remark" placeholder="补充约定、结算周期等说明" />
                        </el-form-item>
                      </el-col>
                    </el-row>
                  </el-form>
                </div>

                <!-- 下半区：该事项月度收入填报与明细 -->
                <div class="expand-section">
                  <div class="expand-sec-head">
                    <span>💰 {{ selectedYear }} 年月度收入填报与明细</span>
                    <div style="display: flex; align-items: center; gap: 10px">
                      <el-upload
                        v-if="(row.name || '').includes('大黄鹅') || (row.name || '').includes('弹簧机') || row.code === 'VAS-01' || row.code === 'VAS-01B'"
                        :show-file-list="false"
                        accept=".xlsx,.xls"
                        :http-request="(opt) => uploadDahuangeExcel(row, opt)"
                      >
                        <el-button type="primary" plain size="small" :loading="expandStates[row.projectId].importingExcel">
                          上传账单 Excel（自动按月汇总）
                        </el-button>
                      </el-upload>
                      <span class="card-tip">填写某月收入与成本后点击「保存收入」，上方汇总表与看板图表自动同步重算</span>
                    </div>
                  </div>
                  <div class="income-quick-bar">
                    <el-date-picker
                      v-model="expandStates[row.projectId].newIncome.period"
                      type="month"
                      value-format="YYYY-MM"
                      format="YYYY年MM月"
                      :clearable="false"
                      size="small"
                      style="width: 132px"
                    />
                    <el-input-number
                      v-model="expandStates[row.projectId].newIncome.revenue"
                      :precision="2"
                      :controls="false"
                      size="small"
                      placeholder="本月收入(元)"
                      style="width: 125px"
                    />
                    <el-input-number
                      v-model="expandStates[row.projectId].newIncome.cost"
                      :precision="2"
                      :controls="false"
                      size="small"
                      placeholder="本月成本(元)"
                      style="width: 125px"
                    />
                    <el-input-number
                      v-model="expandStates[row.projectId].newIncome.metricValue"
                      :precision="2"
                      :controls="false"
                      size="small"
                      :placeholder="row.metricLabel ? `${row.metricLabel}(${row.metricUnit || ''})` : '业务指标(可选)'"
                      style="width: 135px"
                    />
                    <el-input
                      v-model="expandStates[row.projectId].newIncome.remark"
                      size="small"
                      placeholder="备注 / 外部对账说明"
                      style="width: 210px"
                    />
                    <el-button
                      type="success"
                      size="small"
                      :loading="expandStates[row.projectId].savingIncome"
                      @click="saveExpandedIncome(row)"
                    >保存收入</el-button>
                  </div>

                  <el-table
                    :data="expandStates[row.projectId].records"
                    v-loading="expandStates[row.projectId].loading"
                    border
                    size="small"
                    empty-text="该年度暂未录入收入明细，可在上方直接填写保存"
                  >
                    <el-table-column prop="period" label="月份" width="95" align="center" />
                    <el-table-column label="收入(元)" width="115" align="right">
                      <template #default="{ row: rec }">¥{{ money(rec.revenue) }}</template>
                    </el-table-column>
                    <el-table-column label="成本(元)" width="115" align="right">
                      <template #default="{ row: rec }">¥{{ money(rec.cost) }}</template>
                    </el-table-column>
                    <el-table-column label="净收益(元)" width="115" align="right">
                      <template #default="{ row: rec }">
                        <strong :class="Number(rec.netProfit) >= 0 ? 'profit-pos' : 'profit-neg'">¥{{ money(rec.netProfit) }}</strong>
                      </template>
                    </el-table-column>
                    <el-table-column label="业务指标" width="110" align="right">
                      <template #default="{ row: rec }">
                        <span v-if="rec.metricValue != null">{{ num(rec.metricValue) }} {{ row.metricUnit || '' }}</span>
                        <span v-else class="muted">-</span>
                      </template>
                    </el-table-column>
                    <el-table-column prop="remark" label="备注说明" min-width="160" show-overflow-tooltip />
                    <el-table-column label="操作" width="115" align="center">
                      <template #default="{ row: rec }">
                        <el-button link type="primary" size="small" @click="editExpandedIncome(row, rec)">编辑</el-button>
                        <el-button link type="danger" size="small" @click="removeExpandedIncome(row, rec)">删除</el-button>
                      </template>
                    </el-table-column>
                  </el-table>
                </div>
              </div>
            </template>
          </el-table-column>
          <el-table-column type="index" label="排名" width="52" align="center" />
          <el-table-column prop="code" label="编码" width="85" />
          <el-table-column prop="name" label="增值项目" min-width="145" show-overflow-tooltip>
            <template #default="{ row }">
              <strong>{{ row.name }}</strong>
              <el-tag v-if="row.opStatus === 'VACANT'" size="small" type="warning" effect="plain" style="margin-left: 6px">空置待招</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="合同 / 合作方" min-width="155" show-overflow-tooltip>
            <template #default="{ row }">
              <div>{{ row.partnerName || '-' }}</div>
              <div v-if="row.contractNo || row.billingTerms" class="cell-sub">
                {{ [row.contractNo, row.billingTerms].filter(Boolean).join(' · ') }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="业务指标" width="115" align="right">
            <template #default="{ row }">
              <span v-if="row.metricValue != null">{{ num(row.metricValue) }} {{ row.metricUnit || '' }}</span>
              <span v-else class="muted">-</span>
            </template>
          </el-table-column>
          <el-table-column label="创收金额(元)" width="115" align="right">
            <template #default="{ row }">¥{{ money(row.revenue) }}</template>
          </el-table-column>
          <el-table-column label="成本支出(元)" width="110" align="right">
            <template #default="{ row }">¥{{ money(row.cost) }}</template>
          </el-table-column>
          <el-table-column label="净收益(元)" width="115" align="right">
            <template #default="{ row }">
              <strong :class="Number(row.netProfit) >= 0 ? 'profit-pos' : 'profit-neg'">¥{{ money(row.netProfit) }}</strong>
            </template>
          </el-table-column>
          <el-table-column label="创收占比" width="88" align="right">
            <template #default="{ row }">{{ num(row.sharePct) }}%</template>
          </el-table-column>
          <el-table-column label="操作" width="105" align="center" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="toggleExpandRow(row)">展开填报</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </template>

    <!-- ==================== TAB 2：月度数据快速填报 ==================== -->
    <template v-else-if="activeTab === 'sheet'">
      <div class="table-card">
        <div class="sheet-toolbar">
          <div class="left">
            <span class="toolbar-label">填报月份：</span>
            <el-date-picker
              v-model="sheetPeriod"
              type="month"
              value-format="YYYY-MM"
              format="YYYY年MM月"
              :clearable="false"
              style="width: 150px"
              @change="loadSheet"
            />
            <el-button type="primary" :loading="savingSheet" :disabled="!sheetDirtyCount" @click="saveSheet">
              保存本月数据<span v-if="sheetDirtyCount">（{{ sheetDirtyCount }} 项）</span>
            </el-button>
            <el-button type="success" plain :loading="syncingSolar" @click="onSyncSolar">
              一键同步光伏电费差价
            </el-button>
          </div>
          <span class="card-tip">各外部独立系统（小卖部/停车场/地磅/充电桩等）按月汇总填报于此，净收益自动计算</span>
        </div>

        <el-table :data="sheetRows" border size="small" v-loading="sheetLoading" show-summary :summary-method="sheetSummary">
          <el-table-column type="index" label="序号" width="50" align="center" />
          <el-table-column prop="code" label="编码" width="85" />
          <el-table-column label="增值项目" min-width="150">
            <template #default="{ row }">
              <div>
                <strong>{{ row.name }}</strong>
                <el-tag v-if="row.opStatus === 'VACANT'" size="small" type="warning" effect="plain" style="margin-left: 6px">空置</el-tag>
              </div>
              <div class="cell-sub">{{ row.partnerName || categoryLabel(row.category) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="本月收入(元)" width="135" align="right">
            <template #default="{ row }">
              <el-input-number v-model="row.revenue" :precision="2" :controls="false" size="small" style="width: 115px"
                               @change="() => onSheetEdit(row)" />
            </template>
          </el-table-column>
          <el-table-column label="本月成本(元)" width="135" align="right">
            <template #default="{ row }">
              <el-input-number v-model="row.cost" :precision="2" :controls="false" size="small" style="width: 115px"
                               @change="() => onSheetEdit(row)" />
            </template>
          </el-table-column>
          <el-table-column label="本月净收益(元)" width="120" align="right">
            <template #default="{ row }">
              <strong :class="liveNet(row) >= 0 ? 'profit-pos' : 'profit-neg'">¥{{ money(liveNet(row)) }}</strong>
            </template>
          </el-table-column>
          <el-table-column label="核心业务指标" width="165" align="right">
            <template #default="{ row }">
              <div class="metric-cell">
                <el-input-number v-model="row.metricValue" :precision="2" :controls="false" size="small"
                                 :placeholder="row.metricLabel || '可选'" style="width: 105px"
                                 @change="() => onSheetEdit(row)" />
                <span class="metric-unit">{{ row.metricUnit || '' }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="数据来源" width="95" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.sourceType === 'AUTO_SOLAR' ? 'success' : (row.sourceType === 'API' ? 'primary' : 'info')" effect="plain">
                {{ row.sourceType === 'AUTO_SOLAR' ? '光伏同步' : (row.sourceType === 'API' ? '接口同步' : '月报录入') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="月度备注 / 外部单号说明" min-width="180">
            <template #default="{ row }">
              <el-input v-model="row.remark" size="small" placeholder="可选备注" @input="() => onSheetEdit(row)" />
            </template>
          </el-table-column>
        </el-table>
      </div>
    </template>

    <!-- ==================== TAB 3：增值项目目录（自由扩展） ==================== -->
    <template v-else>
      <div class="table-card">
        <div class="sheet-toolbar">
          <div class="left">
            <el-button type="primary" @click="openProjectDialog(null)"><el-icon><Plus /></el-icon>新增增值项目</el-button>
            <el-button @click="loadProjects">刷新列表</el-button>
          </div>
          <span class="card-tip">可自由新增任意园区增值业务（不限于预置 13 项），支持配置业务指标单位、年度目标与招商状态</span>
        </div>

        <el-table :data="projects" border size="small" v-loading="projLoading">
          <el-table-column prop="sortOrder" label="排序" width="65" align="center" />
          <el-table-column prop="code" label="编码" width="95" />
          <el-table-column prop="name" label="增值项目名称" min-width="160" />
          <el-table-column label="业务分类" width="115" align="center">
            <template #default="{ row }">{{ categoryLabel(row.category) }}</template>
          </el-table-column>
          <el-table-column label="数据来源" width="135" align="center">
            <template #default="{ row }">{{ dataSourceLabel(row.dataSource) }}</template>
          </el-table-column>
          <el-table-column label="经营状态" width="100" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.opStatus === 'ACTIVE' ? 'success' : (row.opStatus === 'VACANT' ? 'warning' : 'info')">
                {{ statusLabel(row.opStatus) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="partnerName" label="合作方 / 外部系统" min-width="140" show-overflow-tooltip />
          <el-table-column label="核心指标" width="115" align="center">
            <template #default="{ row }">{{ row.metricLabel ? `${row.metricLabel}(${row.metricUnit || '-'})` : '-' }}</template>
          </el-table-column>
          <el-table-column label="年度创收目标(元)" width="130" align="right">
            <template #default="{ row }">{{ Number(row.annualTarget || 0) > 0 ? `¥${money(row.annualTarget)}` : '-' }}</template>
          </el-table-column>
          <el-table-column prop="remark" label="备注" min-width="150" show-overflow-tooltip />
          <el-table-column label="操作" width="120" align="center" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openProjectDialog(row)">编辑</el-button>
              <el-button link type="danger" @click="removeProject(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </template>

    <!-- 新增 / 编辑增值项目弹窗 -->
    <el-dialog v-model="projDialog.visible" :title="projForm.id ? '编辑增值项目' : '新增增值项目'" width="580px" destroy-on-close>
      <el-form :model="projForm" label-width="115px">
        <el-form-item label="项目名称" required>
          <el-input v-model="projForm.name" placeholder="如：小卖部、叉车租赁、冷链增值等" />
        </el-form-item>
        <el-form-item label="项目编码">
          <el-input v-model="projForm.code" placeholder="留空自动生成（如 VAS-14）" />
        </el-form-item>
        <el-form-item label="业务分类">
          <el-select v-model="projForm.category" style="width: 100%">
            <el-option label="场地承包（小卖部/广告/食堂/快递柜等）" value="VENUE" />
            <el-option label="流量/计量分成（停车/地磅/充电桩等）" value="TRAFFIC" />
            <el-option label="能源差价（光伏电费差价等）" value="ENERGY_SPREAD" />
            <el-option label="佣金/服务（保险/四害消杀介绍费等）" value="COMMISSION" />
            <el-option label="其他增值业务" value="OTHER" />
          </el-select>
        </el-form-item>
        <el-form-item label="数据来源">
          <el-select v-model="projForm.dataSource" style="width: 100%">
            <el-option label="外部独立系统月报（手工填报汇总）" value="EXTERNAL_MANUAL" />
            <el-option label="本系统水电账期光伏差价自动同步" value="INTERNAL_SOLAR" />
            <el-option label="外部系统 API 自动推送" value="EXTERNAL_API" />
          </el-select>
        </el-form-item>
        <el-form-item label="经营状态">
          <el-radio-group v-model="projForm.opStatus">
            <el-radio value="ACTIVE">在营</el-radio>
            <el-radio value="VACANT">空置待招</el-radio>
            <el-radio value="DISABLED">停用</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="合作方/独立系统">
          <el-input v-model="projForm.partnerName" placeholder="如：独立停车场系统、合作运营商名称" />
        </el-form-item>
        <el-row :gutter="10">
          <el-col :span="14">
            <el-form-item label="业务指标名称">
              <el-input v-model="projForm.metricLabel" placeholder="如：车次、充电电量" />
            </el-form-item>
          </el-col>
          <el-col :span="10">
            <el-form-item label="单位" label-width="52px">
              <el-input v-model="projForm.metricUnit" placeholder="次/度/吨" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="10">
          <el-col :span="14">
            <el-form-item label="年度创收目标">
              <el-input-number v-model="projForm.annualTarget" :min="0" :precision="2" :controls="false" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="10">
            <el-form-item label="排序" label-width="52px">
              <el-input-number v-model="projForm.sortOrder" :min="0" :controls="false" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="备注">
          <el-input v-model="projForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="projDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="savingProj" @click="submitProject">保存</el-button>
      </template>
    </el-dialog>

    <!-- 单项目月度下钻抽屉 -->
    <el-drawer v-model="historyDrawer.visible" :title="`${historyDrawer.project?.name || ''} · ${selectedYear}年月度明细`" size="560px">
      <el-table :data="historyDrawer.rows" border size="small" v-loading="historyDrawer.loading">
        <el-table-column prop="period" label="月份" width="90" align="center" />
        <el-table-column label="收入(元)" width="105" align="right">
          <template #default="{ row }">¥{{ money(row.revenue) }}</template>
        </el-table-column>
        <el-table-column label="成本(元)" width="105" align="right">
          <template #default="{ row }">¥{{ money(row.cost) }}</template>
        </el-table-column>
        <el-table-column label="净收益(元)" width="105" align="right">
          <template #default="{ row }"><strong>¥{{ money(row.netProfit) }}</strong></template>
        </el-table-column>
        <el-table-column prop="remark" label="备注" show-overflow-tooltip />
      </el-table>
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import * as echarts from 'echarts'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download, Plus } from '@element-plus/icons-vue'
import { vasApi } from '@/api/vas'
import { downloadBlob, money, num } from '../energy/feePeriod'

const now = new Date()
const currentYear = now.getFullYear()
const currentMonthStr = `${currentYear}-${String(now.getMonth() + 1).padStart(2, '0')}`

const activeTab = ref('dashboard')
const selectedYear = ref(currentYear)
const selectedMonth = ref('')
const yearOptions = computed(() => [currentYear - 2, currentYear - 1, currentYear, currentYear + 1])
const scopeLabel = computed(() => (selectedMonth.value ? `${selectedMonth.value.slice(0, 4)}年${Number(selectedMonth.value.slice(5))}月` : `${selectedYear.value}年全年`))

// ---- 看板状态
const dashLoading = ref(false)
const exporting = ref(false)
const summary = ref({
  year: currentYear, month: null, totalRevenue: 0, totalCost: 0, totalNetProfit: 0,
  totalTarget: 0, targetRate: 0, totalProjects: 0, activeCount: 0, vacantCount: 0, disabledCount: 0
})
const monthlySeries = ref([])
const projectBreakdown = ref([])
const vacantProjects = ref([])

const profitMarginText = computed(() => {
  const rev = Number(summary.value.totalRevenue || 0)
  const net = Number(summary.value.totalNetProfit || 0)
  if (rev <= 0) return '-'
  return `${((net / rev) * 100).toFixed(1)}%`
})

const trendChartEl = ref(null)
const pieChartEl = ref(null)
let trendChart = null
let pieChart = null

function renderCharts() {
  if (activeTab.value !== 'dashboard') return
  if (trendChartEl.value) {
    if (!trendChart) trendChart = echarts.init(trendChartEl.value)
    trendChart.setOption({
      tooltip: { trigger: 'axis' },
      legend: { data: ['月度创收', '月度成本', '月度净收益'], bottom: 0 },
      grid: { top: 20, left: 55, right: 20, bottom: 34 },
      xAxis: { type: 'category', data: monthlySeries.value.map(x => x.label) },
      yAxis: { type: 'value', axisLabel: { formatter: (v) => (v >= 10000 ? `${(v / 10000).toFixed(1)}万` : v) } },
      series: [
        { name: '月度创收', type: 'bar', barMaxWidth: 18, itemStyle: { color: '#3b82f6', borderRadius: [4, 4, 0, 0] }, data: monthlySeries.value.map(x => Number(x.revenue || 0)) },
        { name: '月度成本', type: 'bar', barMaxWidth: 18, itemStyle: { color: '#94a3b8', borderRadius: [4, 4, 0, 0] }, data: monthlySeries.value.map(x => Number(x.cost || 0)) },
        { name: '月度净收益', type: 'line', smooth: true, itemStyle: { color: '#10b981' }, data: monthlySeries.value.map(x => Number(x.netProfit || 0)) }
      ]
    })
  }
  if (pieChartEl.value) {
    if (!pieChart) pieChart = echarts.init(pieChartEl.value)
    const pieData = projectBreakdown.value
      .filter(p => Number(p.revenue || 0) > 0)
      .map(p => ({ name: p.name, value: Number(p.revenue) }))
    pieChart.setOption({
      tooltip: { trigger: 'item', formatter: '{b}<br/>创收：¥{c} ({d}%)' },
      series: [{
        type: 'pie',
        radius: ['42%', '70%'],
        center: ['50%', '50%'],
        label: { formatter: '{b}\n{d}%', fontSize: 11 },
        data: pieData.length ? pieData : [{ name: '暂无创收数据', value: 0, itemStyle: { color: '#e2e8f0' } }]
      }]
    })
  }
}

async function loadDashboard() {
  dashLoading.value = true
  try {
    const res = await vasApi.dashboard({ year: selectedYear.value, month: selectedMonth.value || undefined })
    summary.value = res?.summary || summary.value
    monthlySeries.value = res?.monthlySeries || []
    projectBreakdown.value = res?.projectBreakdown || []
    vacantProjects.value = res?.vacantProjects || []
    await nextTick()
    renderCharts()
  } finally {
    dashLoading.value = false
  }
}

function onYearChange() {
  selectedMonth.value = ''
  loadDashboard()
}

// ---- 月度填报状态
const sheetPeriod = ref(currentMonthStr)
const sheetLoading = ref(false)
const savingSheet = ref(false)
const syncingSolar = ref(false)
const sheetRows = ref([])
const sheetDirty = reactive(new Set())
const sheetDirtyCount = computed(() => sheetDirty.size)

function liveNet(row) {
  return Math.round((Number(row.revenue || 0) - Number(row.cost || 0)) * 100) / 100
}
function onSheetEdit(row) {
  sheetDirty.add(row.projectId)
}

async function loadSheet() {
  sheetLoading.value = true
  try {
    sheetRows.value = (await vasApi.monthlySheet(sheetPeriod.value)) || []
    sheetDirty.clear()
  } finally {
    sheetLoading.value = false
  }
}

async function saveSheet() {
  const dirtyRows = sheetRows.value.filter(r => sheetDirty.has(r.projectId))
  if (!dirtyRows.length) return
  savingSheet.value = true
  try {
    const res = await vasApi.saveMonthlyBatch({
      period: sheetPeriod.value,
      rows: dirtyRows.map(r => ({
        projectId: r.projectId,
        revenue: Number(r.revenue || 0),
        cost: Number(r.cost || 0),
        metricValue: r.metricValue == null ? null : Number(r.metricValue),
        sourceType: r.sourceType || 'MANUAL',
        remark: r.remark || ''
      }))
    })
    ElMessage.success(`已保存 ${res?.saved || dirtyRows.length} 项月度数据，看板已更新`)
    await loadSheet()
    loadDashboard()
  } finally {
    savingSheet.value = false
  }
}

async function onSyncSolar() {
  syncingSolar.value = true
  try {
    await vasApi.syncSolar(sheetPeriod.value)
    ElMessage.success(`已从 ${sheetPeriod.value} 水电账期同步光伏电费差价`)
    await loadSheet()
    loadDashboard()
  } finally {
    syncingSolar.value = false
  }
}

// ---- 项目目录管理
const projLoading = ref(false)
const savingProj = ref(false)
const projects = ref([])
const projDialog = reactive({ visible: false })
const projForm = reactive({
  id: null, code: '', name: '', category: 'VENUE', dataSource: 'EXTERNAL_MANUAL',
  opStatus: 'ACTIVE', partnerName: '', metricLabel: '', metricUnit: '',
  annualTarget: 0, sortOrder: null, remark: ''
})

async function loadProjects() {
  projLoading.value = true
  try {
    projects.value = (await vasApi.projects(true)) || []
  } finally {
    projLoading.value = false
  }
}

function openProjectDialog(row) {
  Object.assign(projForm, row
    ? {
        id: row.id, code: row.code || '', name: row.name || '', category: row.category || 'OTHER',
        dataSource: row.dataSource || 'EXTERNAL_MANUAL', opStatus: row.opStatus || 'ACTIVE',
        partnerName: row.partnerName || '', metricLabel: row.metricLabel || '', metricUnit: row.metricUnit || '',
        annualTarget: Number(row.annualTarget || 0), sortOrder: row.sortOrder ?? null, remark: row.remark || ''
      }
    : {
        id: null, code: '', name: '', category: 'VENUE', dataSource: 'EXTERNAL_MANUAL',
        opStatus: 'ACTIVE', partnerName: '', metricLabel: '', metricUnit: '',
        annualTarget: 0, sortOrder: null, remark: ''
      })
  projDialog.visible = true
}

async function submitProject() {
  if (!projForm.name?.trim()) return ElMessage.warning('请填写增值项目名称')
  savingProj.value = true
  try {
    await vasApi.saveProject({ ...projForm })
    ElMessage.success(projForm.id ? '已更新增值项目' : '已新增增值项目')
    projDialog.visible = false
    await loadProjects()
    await loadDashboard()
    if (activeTab.value === 'sheet') await loadSheet()
  } finally {
    savingProj.value = false
  }
}

async function removeProject(row) {
  await ElMessageBox.confirm(`确定删除增值项目「${row.name}」及其全部月度历史数据？`, '删除增值项目', {
    type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消'
  })
  await vasApi.deleteProject(row.id)
  ElMessage.success('已删除')
  await loadProjects()
  await loadDashboard()
}

// ---- 展开行状态（每个事项独立维护合同信息表单与月度收入明细）
const dashTableRef = ref(null)
const expandStates = reactive({})

function initExpandState(row) {
  const pid = row.projectId
  if (!expandStates[pid]) {
    expandStates[pid] = {
      loading: false,
      savingContract: false,
      savingIncome: false,
      importingExcel: false,
      contract: {
        partnerName: row.partnerName || '',
        contractNo: row.contractNo || '',
        contractStart: row.contractStart || '',
        contractEnd: row.contractEnd || '',
        contractAmount: row.contractAmount == null ? null : Number(row.contractAmount),
        billingTerms: row.billingTerms || '',
        contactName: row.contactName || '',
        contactPhone: row.contactPhone || '',
        opStatus: row.opStatus || 'ACTIVE',
        remark: row.remark || ''
      },
      newIncome: {
        period: selectedMonth.value || currentMonthStr,
        revenue: null,
        cost: 0,
        metricValue: null,
        remark: ''
      },
      records: []
    }
  } else {
    Object.assign(expandStates[pid].contract, {
      partnerName: row.partnerName || '',
      contractNo: row.contractNo || '',
      contractStart: row.contractStart || '',
      contractEnd: row.contractEnd || '',
      contractAmount: row.contractAmount == null ? null : Number(row.contractAmount),
      billingTerms: row.billingTerms || '',
      contactName: row.contactName || '',
      contactPhone: row.contactPhone || '',
      opStatus: row.opStatus || 'ACTIVE',
      remark: row.remark || ''
    })
  }
}

async function loadExpandedRecords(projectId) {
  const st = expandStates[projectId]
  if (!st) return
  st.loading = true
  try {
    st.records = (await vasApi.projectHistory(projectId, selectedYear.value)) || []
  } finally {
    st.loading = false
  }
}

async function onExpandRow(row, expandedRows) {
  const isOpen = Array.isArray(expandedRows) && expandedRows.some((r) => r.projectId === row.projectId)
  if (!isOpen) return
  initExpandState(row)
  await loadExpandedRecords(row.projectId)
}

function toggleExpandRow(row) {
  dashTableRef.value?.toggleRowExpansion(row)
}

async function saveExpandedContract(row) {
  const st = expandStates[row.projectId]
  if (!st) return
  st.savingContract = true
  try {
    const c = st.contract
    await vasApi.saveProject({
      id: row.projectId,
      code: row.code,
      name: row.name,
      category: row.category,
      dataSource: row.dataSource,
      opStatus: c.opStatus,
      partnerName: c.partnerName,
      contractNo: c.contractNo,
      contractStart: c.contractStart || null,
      contractEnd: c.contractEnd || null,
      contractAmount: c.contractAmount,
      billingTerms: c.billingTerms,
      contactName: c.contactName,
      contactPhone: c.contactPhone,
      metricLabel: row.metricLabel,
      metricUnit: row.metricUnit,
      annualTarget: row.annualTarget,
      remark: c.remark
    })
    ElMessage.success(`已保存「${row.name}」的合同信息`)
    await Promise.all([loadProjects(), loadDashboard()])
  } finally {
    st.savingContract = false
  }
}

async function saveExpandedIncome(row) {
  const st = expandStates[row.projectId]
  if (!st) return
  const ni = st.newIncome
  if (!ni.period) return ElMessage.warning('请选择月份')
  if (ni.revenue == null) return ElMessage.warning('请填写本月收入金额')
  st.savingIncome = true
  try {
    await vasApi.saveMonthlyBatch({
      period: ni.period,
      rows: [{
        projectId: row.projectId,
        revenue: Number(ni.revenue || 0),
        cost: Number(ni.cost || 0),
        metricValue: ni.metricValue == null ? null : Number(ni.metricValue),
        sourceType: 'MANUAL',
        remark: ni.remark || ''
      }]
    })
    ElMessage.success(`已保存「${row.name}」${ni.period} 收入，看板汇总已更新`)
    ni.revenue = null
    ni.cost = 0
    ni.metricValue = null
    ni.remark = ''
    await Promise.all([loadExpandedRecords(row.projectId), loadDashboard()])
  } finally {
    st.savingIncome = false
  }
}

function editExpandedIncome(row, rec) {
  const st = expandStates[row.projectId]
  if (!st) return
  st.newIncome.period = rec.period
  st.newIncome.revenue = Number(rec.revenue || 0)
  st.newIncome.cost = Number(rec.cost || 0)
  st.newIncome.metricValue = rec.metricValue == null ? null : Number(rec.metricValue)
  st.newIncome.remark = rec.remark || ''
}

async function removeExpandedIncome(row, rec) {
  await ElMessageBox.confirm(`确定删除「${row.name}」${rec.period} 的收入记录？`, '删除收入记录', {
    type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消'
  })
  await vasApi.deleteRecord(rec.id)
  ElMessage.success('已删除该月收入记录')
  await Promise.all([loadExpandedRecords(row.projectId), loadDashboard()])
}

async function uploadDahuangeExcel(row, { file }) {
  const st = expandStates[row.projectId]
  if (!st || !file) return
  st.importingExcel = true
  try {
    const fd = new FormData()
    fd.append('file', file)
    const res = await vasApi.importDahuange(row.projectId, fd)
    ElMessage.success(`已解析导入 ${res?.importedMonths || 0} 个月数据，实际净入账 ¥${money(res?.totalNetProfit || 0)}`)
    await Promise.all([loadExpandedRecords(row.projectId), loadDashboard()])
  } finally {
    st.importingExcel = false
  }
}

// ---- 下钻抽屉
const historyDrawer = reactive({ visible: false, loading: false, project: null, rows: [] })
async function openHistory(row) {
  historyDrawer.project = row
  historyDrawer.visible = true
  historyDrawer.loading = true
  try {
    historyDrawer.rows = (await vasApi.projectHistory(row.projectId, selectedYear.value)) || []
  } finally {
    historyDrawer.loading = false
  }
}

async function onExportExcel() {
  exporting.value = true
  try {
    const blob = await vasApi.exportExcel(selectedYear.value)
    downloadBlob(blob, `${selectedYear.value}年园区增值创收汇总表.xlsx`)
  } finally {
    exporting.value = false
  }
}

// ---- 辅助标签与表格合计
const categoryLabel = (c) => ({ VENUE: '场地承包', TRAFFIC: '流量分成', ENERGY_SPREAD: '能源差价', COMMISSION: '佣金服务', OTHER: '其他' }[c] || '其他')
const dataSourceLabel = (s) => ({ EXTERNAL_MANUAL: '外部系统月报', INTERNAL_SOLAR: '光伏差价自动同步', EXTERNAL_API: '外部接口同步' }[s] || '外部系统月报')
const statusLabel = (s) => ({ ACTIVE: '在营', VACANT: '空置待招', DISABLED: '已停用' }[s] || '在营')

function dashSummary({ columns, data }) {
  const sum = (f) => data.reduce((a, r) => a + Number(f(r) || 0), 0)
  return columns.map((c, i) => {
    if (i === 0) return '合计'
    if (c.label === '创收金额(元)') return '¥' + money(sum(r => r.revenue))
    if (c.label === '成本支出(元)') return '¥' + money(sum(r => r.cost))
    if (c.label === '净收益(元)') return '¥' + money(sum(r => r.netProfit))
    if (c.label === '创收占比') return data.some(r => Number(r.revenue) > 0) ? '100%' : '0%'
    return ''
  })
}

function sheetSummary({ columns, data }) {
  const sum = (f) => data.reduce((a, r) => a + Number(f(r) || 0), 0)
  return columns.map((c, i) => {
    if (i === 0) return '合计'
    if (c.label === '本月收入(元)') return '¥' + money(sum(r => r.revenue))
    if (c.label === '本月成本(元)') return '¥' + money(sum(r => r.cost))
    if (c.label === '本月净收益(元)') return '¥' + money(sum(liveNet))
    return ''
  })
}

watch(activeTab, async (tab) => {
  if (tab === 'dashboard') {
    await nextTick()
    if (trendChart) { trendChart.dispose(); trendChart = null }
    if (pieChart) { pieChart.dispose(); pieChart = null }
    await loadDashboard()
  } else if (tab === 'sheet') {
    await loadSheet()
  } else {
    await loadProjects()
  }
})

const onResize = () => { trendChart?.resize(); pieChart?.resize() }
onMounted(async () => {
  window.addEventListener('resize', onResize)
  await Promise.all([loadProjects(), loadDashboard()])
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  trendChart?.dispose()
  pieChart?.dispose()
})
</script>

<style scoped>
.vas-hub { display: flex; flex-direction: column; gap: 12px; }
.hub-header { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 12px; }
.hub-title-area h2 { margin: 0; font-size: 18px; font-weight: 700; }
.hub-sub { font-size: 12px; color: var(--el-text-color-secondary); }
.hub-actions { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.filter-bar { background: var(--el-fill-color-blank); padding: 12px 16px 0; border-radius: 8px; border: 1px solid var(--el-border-color-lighter); }
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 12px; }
.kpi-card { padding: 16px 18px; border-radius: 10px; background: var(--el-fill-color-blank); border: 1px solid var(--el-border-color-lighter); border-left: 4px solid #3b82f6; }
.kpi-card.cost { border-left-color: #94a3b8; }
.kpi-card.profit { border-left-color: #10b981; }
.kpi-card.status { border-left-color: #f59e0b; }
.kpi-label { font-size: 12px; color: var(--el-text-color-secondary); margin-bottom: 6px; }
.kpi-value { font-size: 24px; font-weight: 700; font-variant-numeric: tabular-nums; margin-bottom: 6px; }
.kpi-unit { font-size: 13px; font-weight: 400; color: var(--el-text-color-secondary); }
.kpi-meta { font-size: 12px; color: var(--el-text-color-secondary); }
.chart-row { display: grid; grid-template-columns: 2fr 1fr; gap: 12px; }
@media (max-width: 1080px) { .chart-row { grid-template-columns: 1fr; } }
.chart-card { background: var(--el-fill-color-blank); border: 1px solid var(--el-border-color-lighter); border-radius: 10px; padding: 14px 16px; }
.card-head { display: flex; justify-content: space-between; align-items: center; font-weight: 600; font-size: 14px; }
.card-tip { font-size: 12px; font-weight: 400; color: var(--el-text-color-secondary); }
.chart-box { height: 270px; width: 100%; margin-top: 8px; }
.table-card { background: var(--el-fill-color-blank); border: 1px solid var(--el-border-color-lighter); border-radius: 10px; padding: 14px 16px; }
.sheet-toolbar { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 10px; margin-bottom: 12px; }
.sheet-toolbar .left { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.toolbar-label { font-size: 13px; color: var(--el-text-color-regular); }
.metric-cell { display: inline-flex; align-items: center; gap: 4px; }
.metric-unit { font-size: 12px; color: var(--el-text-color-secondary); min-width: 18px; text-align: left; }
.cell-sub { font-size: 11px; color: var(--el-text-color-secondary); }
.profit-pos { color: #059669; }
.profit-neg { color: #dc2626; }
.muted { color: var(--el-text-color-placeholder); }
.expand-panel { padding: 12px 18px; background: var(--el-fill-color-lighter); display: flex; flex-direction: column; gap: 14px; }
.expand-section { background: var(--el-fill-color-blank); border: 1px solid var(--el-border-color-lighter); border-radius: 8px; padding: 12px 14px; }
.expand-sec-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px; font-weight: 600; font-size: 13px; }
.income-quick-bar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 10px; padding: 8px 10px; border-radius: 6px; background: var(--el-fill-color-lighter); }
</style>
