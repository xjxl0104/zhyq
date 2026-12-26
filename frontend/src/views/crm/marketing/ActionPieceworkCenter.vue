<template>
  <div :class="embedded ? 'action-center' : 'page-container mkt-page action-center'">
    <div class="header-bar">
      <div>
        <h2 class="page-title">直营零底薪 S1~S6 过程动作计件中心</h2>
        <p class="page-sub">小单先行（3 / 7 / 12 / 8 / 70 元 · 不限户数 · 无陪访费）· S6 首月发货自动定级补差 · 90 天三要素去重 · 按人 15% 抽查 · 最低工资托底冲抵</p>
      </div>
      <div class="header-actions">
        <el-date-picker v-model="bizMonth" type="month" value-format="YYYY-MM" :clearable="false" size="small"
                        style="width: 128px" @change="loadAll" />
        <el-button size="small" @click="loadAll" :loading="loading">刷新</el-button>
        <el-button size="small" type="success" plain @click="openSubmitDialog()">+ 提报动作(S1~S5)</el-button>
        <el-button size="small" type="primary" plain @click="openS6Dialog">S6 首月定级补差</el-button>
        <el-button size="small" type="warning" plain @click="runSampleSpotChecks">抽取 15% 抽查池</el-button>
        <el-button size="small" type="primary" @click="runLockDay5">5日锁单入知人</el-button>
        <el-button size="small" plain @click="exportPayslips">导出动作工资表</el-button>
      </div>
    </div>

    <el-row :gutter="12" class="kpi-row">
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">当月动作提报总数</div>
          <div class="kpi-val">{{ records.length }} <span class="unit">笔</span></div>
          <div class="kpi-sub">含零元重复跟进 {{ zeroDupCount }} 笔</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">待经理 48h 审核</div>
          <div class="kpi-val warning">{{ pendingAuditCount }} <span class="unit">笔</span></div>
          <div class="kpi-sub">超 48h 需运营升级核定</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">已审合格动作费</div>
          <div class="kpi-val success">¥{{ approvedTotal }}</div>
          <div class="kpi-sub">小单先行 + S6 首月补差</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">15% 抽查待核 / 冲红追回</div>
          <div class="kpi-val danger">{{ pendingSpotCount }} / {{ fraudRecoveries.length }}</div>
          <div class="kpi-sub">查实造假触发一票否决 + M 2倍倒扣</div>
        </div>
      </el-col>
    </el-row>

    <el-alert v-if="loadError" :title="loadError" type="warning" show-icon :closable="false" style="margin-bottom: 4px" />

    <el-tabs v-model="activeTab" class="main-tabs" @tab-change="onTabChange">
      <!-- Tab 1: 动作提报明细与M审核 -->
      <el-tab-pane :label="`① 动作提报与审核明细 (${records.length})`" name="records">
        <div class="filter-bar">
          <el-select v-model="filter.stageCode" placeholder="全部阶段" clearable size="small" style="width: 120px">
            <el-option v-for="s in ['S1','S2','S3','S4','S5','S6']" :key="s" :label="s" :value="s" />
          </el-select>
          <el-select v-model="filter.auditStatus" placeholder="全部状态" clearable size="small" style="width: 165px">
            <el-option label="待经理审核" value="PENDING_M_AUDIT" />
            <el-option label="已审核通过" value="APPROVED" />
            <el-option label="已驳回" value="REJECTED" />
            <el-option label="90天零元重复" value="ZERO_DUPLICATE" />
            <el-option label="造假一票否决" value="FRAUD_VETOED" />
          </el-select>
          <el-input v-model="filter.keyword" placeholder="客户名 / 电话 / 提交人ID" clearable size="small" style="width: 210px" />
        </div>

        <el-table :data="filteredRecords" v-loading="loading" border stripe size="small">
          <el-table-column prop="id" label="ID" width="65" />
          <el-table-column prop="stageCode" label="阶段" width="65" align="center">
            <template #default="{ row }"><el-tag size="small">{{ row.stageCode }}</el-tag></template>
          </el-table-column>
          <el-table-column prop="promoterId" label="提交人" width="110">
            <template #default="{ row }">{{ staffName(row.promoterId) }}</template>
          </el-table-column>
          <el-table-column prop="managerId" label="审核经理" width="105">
            <template #default="{ row }">{{ row.managerId ? staffName(row.managerId) : '—' }}</template>
          </el-table-column>
          <el-table-column prop="customerName" label="客户 / 品牌" min-width="150">
            <template #default="{ row }">
              <div>{{ row.customerName }}</div>
              <div v-if="row.brandShopName" class="sub-note">{{ row.brandShopName }}</div>
            </template>
          </el-table-column>
          <el-table-column prop="contactPhone" label="决策人电话" width="120" />
          <el-table-column label="核验信息" width="145">
            <template #default="{ row }">
              <span v-if="row.gpsDistanceM != null">LBS {{ row.gpsDistanceM }}m</span>
              <el-tag v-else-if="row.stageCode === 'S3'" size="small" type="warning">首次拜访·待核定位</el-tag>
              <span v-else-if="row.showingCode">码 {{ row.showingCode }}</span>
              <span v-else-if="row.trueupTier">定级 {{ row.trueupTier }}</span>
              <span v-else class="sub-note">—</span>
            </template>
          </el-table-column>
          <el-table-column label="先行 / 补差" width="135" align="right">
            <template #default="{ row }">
              ¥{{ row.basePaidAmount }}
              <span v-if="Number(row.trueupDiffAmount) > 0" style="color:#16a34a"> +¥{{ row.trueupDiffAmount }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="130">
            <template #default="{ row }">
              <el-tag size="small" :type="statusTag(row.auditStatus)">{{ statusLabel(row.auditStatus) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="submittedAt" label="提交时间" width="155" />
          <el-table-column label="操作" width="185" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openEvidence(row)">看证据</el-button>
              <template v-if="row.auditStatus === 'PENDING_M_AUDIT'">
                <el-button link type="success" size="small" @click="doAudit(row, true)">通过</el-button>
                <el-button link type="danger" size="small" @click="doAudit(row, false)">驳回</el-button>
              </template>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- Tab 2: 15%抽查与冲红追回 -->
      <el-tab-pane :label="`② 15% 运营抽查与追回 (${spotChecks.length})`" name="spot">
        <el-table :data="spotChecks" border stripe size="small" style="margin-bottom: 16px">
          <el-table-column prop="id" label="工单ID" width="75" />
          <el-table-column prop="actionRecordId" label="动作ID" width="80" />
          <el-table-column label="提交人" width="110">
            <template #default="{ row }">{{ staffName(row.promoterId) }}</template>
          </el-table-column>
          <el-table-column label="审批M" width="105">
            <template #default="{ row }">{{ row.managerId ? staffName(row.managerId) : '—' }}</template>
          </el-table-column>
          <el-table-column prop="checkStatus" label="抽查状态" width="145" />
          <el-table-column prop="checkerName" label="核查人" width="100" />
          <el-table-column prop="checkNote" label="核查备注" min-width="180" />
          <el-table-column label="定性" width="160" fixed="right">
            <template #default="{ row }">
              <template v-if="row.checkStatus === 'PENDING'">
                <el-button link type="success" size="small" @click="doResolveSpot(row, true)">真实有效</el-button>
                <el-button link type="danger" size="small" @click="doResolveSpot(row, false)">查实造假</el-button>
              </template>
              <span v-else class="sub-note">已定性</span>
            </template>
          </el-table-column>
        </el-table>

        <h4 style="margin: 12px 0 8px">锁单后查实造假 · 须财务人工冲红追回清单（{{ fraudRecoveries.length }} 笔）</h4>
        <el-table :data="fraudRecoveries" border stripe size="small">
          <el-table-column prop="actionRecordId" label="动作ID" width="85" />
          <el-table-column label="提交人" width="110">
            <template #default="{ row }">{{ staffName(row.promoterId) }}</template>
          </el-table-column>
          <el-table-column label="审批M" width="105">
            <template #default="{ row }">{{ row.managerId ? staffName(row.managerId) : '—' }}</template>
          </el-table-column>
          <el-table-column prop="checkNote" label="核查说明" min-width="220" />
          <el-table-column prop="checkedAt" label="定性时间" width="165" />
        </el-table>
      </el-tab-pane>

      <!-- Tab 3: 月度动作台账与托底 -->
      <el-tab-pane :label="`③ 月度动作台账与最低工资托底 (${ledgers.length})`" name="ledgers">
        <el-table :data="ledgers" border stripe size="small">
          <el-table-column label="人员" width="120">
            <template #default="{ row }">{{ staffName(row.promoterId) }}</template>
          </el-table-column>
          <el-table-column prop="staffTrack" label="轨道" width="85" />
          <el-table-column prop="selfActionAmount" label="个人动作费" width="110" align="right" />
          <el-table-column prop="s6TrueupAmount" label="S6首月补差" width="110" align="right" />
          <el-table-column prop="mgrAllowanceAmount" label="M督导津贴" width="105" align="right" />
          <el-table-column prop="fraudPenaltyAmount" label="造假倒扣" width="95" align="right" />
          <el-table-column prop="minWageFloor" label="最低工资线" width="105" align="right" />
          <el-table-column prop="floorTopupAmount" label="托底补足" width="100" align="right" />
          <el-table-column prop="finalPayableAmount" label="5日锁单应发" width="115" align="right" />
          <el-table-column label="风控标记" width="120">
            <template #default="{ row }">
              <el-tag v-if="row.fraudVetoed === 1" size="small" type="danger">造假否决</el-tag>
              <el-tag v-else-if="row.conversionFrozen === 1" size="small" type="warning">转化率熔断</el-tag>
              <el-tag v-else size="small" type="success">正常</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="ledgerStatus" label="台账状态" width="120" />
          <el-table-column label="操作" width="125" fixed="right">
            <template #default="{ row }">
              <el-button
                v-if="Number(row.conversionFrozen) === 1"
                link
                type="warning"
                size="small"
                :data-testid="`btn-unfreeze-ledger-${row.id}`"
                @click="doUnfreezeLedger(row)"
              >
                运营总监解冻
              </el-button>
              <span v-else class="sub-note">—</span>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- Tab 4: S1~S6 独立单价配置（支持在线编辑） -->
      <el-tab-pane label="④ S1~S6 独立单价配置" name="rules">
        <el-table :data="rules" border stripe size="small">
          <el-table-column prop="stageCode" label="阶段" width="80" align="center" />
          <el-table-column prop="stageName" label="动作名称" min-width="180" />
          <el-table-column label="小单先行 (200~999单/日)" width="175" align="right">
            <template #default="{ row }">¥{{ row.smallPrice }} 元</template>
          </el-table-column>
          <el-table-column label="中单定级 (1000~2999单/日)" width="185" align="right">
            <template #default="{ row }">¥{{ row.midPrice }} 元</template>
          </el-table-column>
          <el-table-column label="大单定级 (>=3000单/日)" width="175" align="right">
            <template #default="{ row }">¥{{ row.largePrice }} 元</template>
          </el-table-column>
          <el-table-column label="核验闸门" min-width="180">
            <template #default="{ row }">
              <el-tag v-if="row.requireLbs500m === 1" size="small" type="warning" style="margin-right:4px">LBS≤500m</el-tag>
              <el-tag v-if="row.requireP0Scan === 1" size="small" type="danger" style="margin-right:4px">P0扫码</el-tag>
              <el-tag v-if="row.requireMAudit === 1" size="small" type="primary">M 48h审核</el-tag>
              <span v-else class="sub-note">首月真实发货自动触发</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="100" align="center" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openEditRule(row)">编辑单价</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- Tab 5 (阶段 B): 90天三要素去重池 -->
      <el-tab-pane :label="`⑤ 90天三要素去重池 (${dedupRows.length})`" name="dedup">
        <div class="filter-bar">
          <el-select v-model="dedupFilter.stageCode" placeholder="全部阶段" clearable size="small" style="width: 120px" @change="loadDedup">
            <el-option v-for="s in ['S1','S2','S3','S4','S5']" :key="s" :label="s" :value="s" />
          </el-select>
          <el-input v-model="dedupFilter.keyword" placeholder="搜索手机号 / 品牌店铺名 / 信用代码" clearable size="small" style="width: 240px" @keyup.enter="loadDedup" />
          <el-checkbox v-model="dedupFilter.activeOnly" size="small" @change="loadDedup">仅看90天保护期内</el-checkbox>
          <el-button size="small" type="primary" @click="loadDedup">查询去重池</el-button>
        </div>
        <el-table :data="dedupRows" v-loading="dedupLoading" border stripe size="small">
          <el-table-column prop="id" label="ID" width="70" />
          <el-table-column prop="stageCode" label="阶段" width="70" align="center">
            <template #default="{ row }"><el-tag size="small">{{ row.stageCode }}</el-tag></template>
          </el-table-column>
          <el-table-column label="去重要素" width="130">
            <template #default="{ row }">
              {{ { CREDIT_CODE: '统一信用代码', PHONE: '决策人手机', BRAND_SHOP: '品牌/店铺名' }[row.dedupKeyType] || row.dedupKeyType }}
            </template>
          </el-table-column>
          <el-table-column prop="dedupKeyValue" label="锁定值" min-width="190" />
          <el-table-column label="首次计费人" width="115">
            <template #default="{ row }">{{ staffName(row.firstPromoterId) }}</template>
          </el-table-column>
          <el-table-column prop="actionRecordId" label="首单动作ID" width="100" align="center" />
          <el-table-column prop="lockUntil" label="保护期截止" width="165" />
          <el-table-column label="保护状态" width="105" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="isLockActive(row.lockUntil) ? 'warning' : 'info'">
                {{ isLockActive(row.lockUntil) ? '去重保护中' : '已过期' }}
              </el-tag>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <!-- 结构化证据预览抽屉（阶段 B + 在线播放录音与预览图片） -->
    <el-drawer v-model="evidenceDrawer.visible" :title="`动作 #${evidenceDrawer.row?.id || ''} 证据详情`" size="580px" @close="clearPreviewUrls">
      <template v-if="evidenceDrawer.row">
        <el-descriptions :column="2" border size="small" style="margin-bottom: 14px">
          <el-descriptions-item label="动作阶段"><el-tag size="small">{{ evidenceDrawer.row.stageCode }}</el-tag></el-descriptions-item>
          <el-descriptions-item label="提交人">{{ staffName(evidenceDrawer.row.promoterId) }}</el-descriptions-item>
          <el-descriptions-item label="客户名称">{{ evidenceDrawer.row.customerName }}</el-descriptions-item>
          <el-descriptions-item label="决策人电话">{{ evidenceDrawer.row.contactPhone }}</el-descriptions-item>
          <el-descriptions-item label="信用代码">{{ evidenceDrawer.row.creditCode || '—' }}</el-descriptions-item>
          <el-descriptions-item label="审核备注">{{ evidenceDrawer.row.mAuditNote || '—' }}</el-descriptions-item>
        </el-descriptions>

        <!-- S1 结构化展示（支持在线播放与下载录音） -->
        <template v-if="evidenceDrawer.row.stageCode === 'S1' && parsedEvidence">
          <h4 class="ev-title">S1 电话摸底证据</h4>
          <el-descriptions :column="1" border size="small" style="margin-bottom: 12px">
            <el-descriptions-item label="有效通话时长">
              <strong>{{ parsedEvidence.callDurationSec ?? 0 }} 秒</strong>（要求 ≥ 90 秒）
            </el-descriptions-item>
            <el-descriptions-item label="通话录音播放">
              <div v-if="parsedEvidence.callRecording">
                <div v-if="evidenceDrawer.loadingFiles" class="sub-note">录音加载中…</div>
                <div v-else-if="previewUrls[parsedEvidence.callRecording]" style="display:flex;flex-direction:column;gap:6px">
                  <audio controls :src="previewUrls[parsedEvidence.callRecording]" style="width:100%;height:38px" />
                  <div>
                    <el-tag size="small" type="info">{{ parsedEvidence.callRecording }}</el-tag>
                    <a :href="previewUrls[parsedEvidence.callRecording]" :download="`S1录音-${evidenceDrawer.row.id}.mp3`" style="margin-left:10px;font-size:12px;color:#4f46e5">下载录音文件</a>
                  </div>
                </div>
                <span v-else class="sub-note">{{ parsedEvidence.callRecording }}（音频加载失败或无权访问）</span>
              </div>
              <span v-else class="sub-note">未上传</span>
            </el-descriptions-item>
          </el-descriptions>
        </template>

        <!-- S2 结构化展示（支持在线大图预览双截图） -->
        <template v-if="evidenceDrawer.row.stageCode === 'S2' && parsedEvidence">
          <h4 class="ev-title">S2 十项核心云仓画像与双截图</h4>
          <el-descriptions v-if="parsedEvidence.profile" :column="1" border size="small" style="margin-bottom: 12px">
            <el-descriptions-item v-for="f in S2_PROFILE_META" :key="f.key" :label="f.label">
              {{ parsedEvidence.profile[f.key] || '—' }}
            </el-descriptions-item>
          </el-descriptions>
          <el-descriptions :column="1" border size="small" style="margin-bottom: 12px">
            <el-descriptions-item label="决策人微信截图">
              <el-image v-if="previewUrls[parsedEvidence.wechatScreenshot]" :src="previewUrls[parsedEvidence.wechatScreenshot]"
                        :preview-src-list="[previewUrls[parsedEvidence.wechatScreenshot]]" fit="cover" class="ev-thumb" />
              <span v-else>{{ parsedEvidence.wechatScreenshot || '未上传' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="店铺/单量后台截图">
              <el-image v-if="previewUrls[parsedEvidence.shopScreenshot]" :src="previewUrls[parsedEvidence.shopScreenshot]"
                        :preview-src-list="[previewUrls[parsedEvidence.shopScreenshot]]" fit="cover" class="ev-thumb" />
              <span v-else>{{ parsedEvidence.shopScreenshot || '未上传' }}</span>
            </el-descriptions-item>
          </el-descriptions>
        </template>

        <!-- S3 结构化展示（支持在线大图预览水印照与辅助照） -->
        <template v-if="evidenceDrawer.row.stageCode === 'S3' && parsedEvidence">
          <h4 class="ev-title">S3 现场拜访定位与水印照</h4>
          <el-alert
            v-if="evidenceDrawer.row.gpsDistanceM == null"
            type="warning"
            show-icon
            :closable="false"
            style="margin-bottom: 10px"
            title="首次现场拜访（客户档案尚无基线坐标）：请对照下方水印门头照、营业执照/面单地址与打卡坐标核验，审核通过后自动沉淀为客户基线坐标。"
          />
          <el-descriptions :column="1" border size="small" style="margin-bottom: 12px">
            <el-descriptions-item label="服务端核验距离">
              <strong v-if="evidenceDrawer.row.gpsDistanceM != null">{{ evidenceDrawer.row.gpsDistanceM }} 米</strong>
              <strong v-else style="color:#d97706">首次拜访（无基线坐标，审过后沉淀）</strong>
              <span v-if="evidenceDrawer.row.gpsDistanceM != null">（要求 ≤ 500 米）</span>
            </el-descriptions-item>
            <el-descriptions-item label="实时定位坐标">
              <span v-if="parsedEvidence.deviceLocation">
                经度 {{ parsedEvidence.deviceLocation.longitude }}，纬度 {{ parsedEvidence.deviceLocation.latitude }}（{{ parsedEvidence.deviceLocation.recordedAt }}）
              </span>
              <span v-else>—</span>
            </el-descriptions-item>
            <el-descriptions-item label="现场水印照（≥2张）">
              <div v-if="Array.isArray(parsedEvidence.watermarkPhotos) && parsedEvidence.watermarkPhotos.length" class="ev-thumb-list">
                <template v-for="(ref, idx) in parsedEvidence.watermarkPhotos" :key="idx">
                  <el-image v-if="previewUrls[ref]" :src="previewUrls[ref]" :preview-src-list="watermarkPreviewList" fit="cover" class="ev-thumb" />
                  <el-tag v-else size="small">{{ ref }}</el-tag>
                </template>
              </div>
              <span v-else>未上传</span>
            </el-descriptions-item>
            <el-descriptions-item label="名片/执照/面单照">
              <el-image v-if="previewUrls[parsedEvidence.auxEvidenceFile]" :src="previewUrls[parsedEvidence.auxEvidenceFile]"
                        :preview-src-list="[previewUrls[parsedEvidence.auxEvidenceFile]]" fit="cover" class="ev-thumb" />
              <span v-else>{{ parsedEvidence.auxEvidenceFile || '未上传' }}</span>
            </el-descriptions-item>
          </el-descriptions>
        </template>

        <!-- S4 结构化展示（定制报价与客户反馈截图） -->
        <template v-if="evidenceDrawer.row.stageCode === 'S4' && parsedEvidence">
          <h4 class="ev-title">S4 定制报价与比价证据</h4>
          <el-descriptions :column="1" border size="small" style="margin-bottom: 12px">
            <el-descriptions-item label="定制报价与比价方案">{{ parsedEvidence.quoteSummary || '—' }}</el-descriptions-item>
            <el-descriptions-item label="客户反馈截图">
              <el-image v-if="previewUrls[parsedEvidence.feedbackScreenshot]" :src="previewUrls[parsedEvidence.feedbackScreenshot]"
                        :preview-src-list="[previewUrls[parsedEvidence.feedbackScreenshot]]" fit="cover" class="ev-thumb" />
              <span v-else>{{ parsedEvidence.feedbackScreenshot || '未上传' }}</span>
            </el-descriptions-item>
          </el-descriptions>
        </template>

        <el-collapse>
          <el-collapse-item title="查看原始提交证据 JSON" name="raw">
            <pre class="evidence-pre">{{ formattedEvidence }}</pre>
          </el-collapse-item>
        </el-collapse>
      </template>
    </el-drawer>

    <!-- 提报 S1~S5 过程动作弹窗（含 S1~S5 全量硬校验字段） -->
    <el-dialog v-model="submitDlg.visible" title="提报 S1~S5 过程动作（实时入库与防刷核验）" width="640px" :close-on-click-modal="false">
      <el-alert type="info" :closable="false" style="margin-bottom: 12px"
                title="V3.1 证据硬校验已启用：S1 须通话≥90秒并上传录音；S2 须填齐九项画像（信用代码选填）并上传双截图；S3 须选已建档客户+实时定位（已有坐标客户≤500米，首次无基线坐标客户由经理核验后沉淀）+≥2张水印照+名片/执照/面单照；S4 信用代码必填；S5 须 P0 核销码。" />
      <el-form label-width="125px" size="small">
        <el-form-item label="提交人（直营）" required>
          <el-select v-model="submitDlg.form.promoterId" filterable style="width: 100%" placeholder="选择直营 D / M 人员">
            <el-option v-for="o in directOptions" :key="o.promoterId" :label="o.label" :value="o.promoterId" />
          </el-select>
        </el-form-item>
        <el-form-item label="关联直营客户">
          <el-select v-model="submitDlg.form.customerId" filterable clearable style="width: 100%"
                     placeholder="选填（S3 现场拜访必选已建档客户）" @change="onSelectCustomer">
            <el-option v-for="c in directCustomers" :key="c.id" :label="`#${c.id} ${c.name}（${c.phone || '无电话'}）`" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="动作阶段" required>
          <el-select v-model="submitDlg.form.stageCode" style="width: 100%">
            <el-option label="S1 有效电话摸底建档（小单 3 元）" value="S1" />
            <el-option label="S2 微信建联+10项深度画像（小单 7 元）" value="S2" />
            <el-option label="S3 有效现场拜访（小单 12 元 · LBS≤500m）" value="S3" />
            <el-option label="S4 定制报价与比价方案（小单 8 元）" value="S4" />
            <el-option label="S5 有效邀约实地看仓（小单 70 元 · P0扫码）" value="S5" />
          </el-select>
        </el-form-item>
        <el-row :gutter="10">
          <el-col :span="12">
            <el-form-item label="客户名称" required>
              <el-input v-model="submitDlg.form.customerName" placeholder="公司或客户名称" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="决策人电话" required>
              <el-input v-model="submitDlg.form.contactPhone" placeholder="11位手机号" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="10">
          <el-col :span="12">
            <el-form-item label="品牌 / 店铺名">
              <el-input v-model="submitDlg.form.brandShopName" placeholder="用于90天三要素去重" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="统一信用代码" :required="submitDlg.form.stageCode === 'S4'">
              <el-input v-model.trim="submitDlg.form.creditCode" maxlength="18" :placeholder="submitDlg.form.stageCode === 'S4' ? '必填，18位统一信用代码（提交自动补齐客户档案）' : '选填，S4 定制报价阶段必填'" />
            </el-form-item>
          </el-col>
        </el-row>

        <!-- S1 专属证据（拖拽上传） -->
        <template v-if="submitDlg.form.stageCode === 'S1'">
          <el-divider content-position="left">S1 有效电话摸底证据（必传）</el-divider>
          <el-form-item label="有效通话时长(秒)" required>
            <el-input-number v-model="submitDlg.evidence.callDurationSec" :min="0" :max="7200" style="width: 180px" />
            <span class="sub-note" style="margin-left: 8px">须不少于 90 秒</span>
          </el-form-item>
          <el-form-item label="通话录音文件" required>
            <el-upload drag :show-file-list="false" accept=".mp3,.m4a,.aac,.amr,.wav,audio/*"
                       :http-request="(opt) => handleDragUpload(opt, 'audio', 'callRecording')" class="compact-drag-upload">
              <div class="drag-tip">将通话录音拖到此处，或 <em>点击选择文件</em></div>
              <div class="sub-note">支持 MP3/M4A/AAC/AMR/WAV（≤20MB）</div>
            </el-upload>
            <div v-if="submitDlg.evidence.callRecording" class="upload-ok">✓ 已上传录音：{{ submitDlg.evidence.callRecording }}</div>
          </el-form-item>
        </template>

        <!-- S2 专属证据（拖拽上传） -->
        <template v-if="submitDlg.form.stageCode === 'S2'">
          <el-divider content-position="left">S2 核心云仓画像与双截图（信用代码选填，其余必传）</el-divider>
          <el-row :gutter="8">
            <el-col :span="12" v-for="f in S2_PROFILE_META" :key="f.key">
              <el-form-item :label="f.shortLabel" :required="f.key !== 'creditCode'">
                <el-input v-model="submitDlg.evidence.profile[f.key]" :placeholder="f.placeholder" />
              </el-form-item>
            </el-col>
          </el-row>
          <el-form-item label="微信沟通截图" required>
            <el-upload drag :show-file-list="false" accept=".jpg,.jpeg,.png,image/*"
                       :http-request="(opt) => handleDragUpload(opt, 'image', 'wechatScreenshot')" class="compact-drag-upload">
              <div class="drag-tip">将微信沟通需求截图拖到此处，或 <em>点击上传</em>（JPG/PNG）</div>
            </el-upload>
            <div v-if="submitDlg.evidence.wechatScreenshot" class="upload-ok">✓ 已上传：{{ submitDlg.evidence.wechatScreenshot }}</div>
          </el-form-item>
          <el-form-item label="店铺/单量截图" required>
            <el-upload drag :show-file-list="false" accept=".jpg,.jpeg,.png,image/*"
                       :http-request="(opt) => handleDragUpload(opt, 'image', 'shopScreenshot')" class="compact-drag-upload">
              <div class="drag-tip">将店铺主页或发货后台单量截图拖到此处，或 <em>点击上传</em>（JPG/PNG）</div>
            </el-upload>
            <div v-if="submitDlg.evidence.shopScreenshot" class="upload-ok">✓ 已上传：{{ submitDlg.evidence.shopScreenshot }}</div>
          </el-form-item>
        </template>

        <!-- S3 专属证据（拖拽上传） -->
        <template v-if="submitDlg.form.stageCode === 'S3'">
          <el-divider content-position="left">S3 现场拜访定位与水印照（必传）</el-divider>
          <el-form-item label="设备实时定位" required>
            <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap">
              <el-input-number v-model="submitDlg.evidence.deviceLocation.longitude" :precision="6" :step="0.0001" placeholder="经度" style="width:155px" />
              <el-input-number v-model="submitDlg.evidence.deviceLocation.latitude" :precision="6" :step="0.0001" placeholder="纬度" style="width:155px" />
              <el-button size="small" @click="getBrowserLocation">获取当前定位</el-button>
            </div>
            <div class="sub-note">服务端将自动计算该定位与客户登记坐标的球面距离（须 ≤ 500 米）</div>
          </el-form-item>
          <el-form-item label="现场水印照(≥2张)" required>
            <el-upload drag multiple :show-file-list="false" accept=".jpg,.jpeg,.png,image/*"
                       :http-request="(opt) => handleDragUpload(opt, 'image', 'watermarkPhotos', true)" class="compact-drag-upload">
              <div class="drag-tip">将至少 2 张现场水印照拖到此处，或 <em>点击选择多张图片</em></div>
            </el-upload>
            <div v-if="submitDlg.evidence.watermarkPhotos.length" class="upload-ok">
              ✓ 已上传 {{ submitDlg.evidence.watermarkPhotos.length }} 张：{{ submitDlg.evidence.watermarkPhotos.join(', ') }}
            </div>
          </el-form-item>
          <el-form-item label="名片/执照/面单照" required>
            <el-upload drag :show-file-list="false" accept=".jpg,.jpeg,.png,image/*"
                       :http-request="(opt) => handleDragUpload(opt, 'image', 'auxEvidenceFile')" class="compact-drag-upload">
              <div class="drag-tip">将客户名片、营业执照或面单照拖到此处，或 <em>点击上传</em></div>
            </el-upload>
            <div v-if="submitDlg.evidence.auxEvidenceFile" class="upload-ok">✓ 已上传：{{ submitDlg.evidence.auxEvidenceFile }}</div>
          </el-form-item>
        </template>

        <!-- S4 专属证据 -->
        <template v-if="submitDlg.form.stageCode === 'S4'">
          <el-divider content-position="left">S4 报价与比价方案说明</el-divider>
          <el-form-item label="报价方案备注">
            <el-input v-model="submitDlg.evidence.quoteSummary" type="textarea" :rows="2" placeholder="简述报价区间、对标竞品仓方案等" />
          </el-form-item>
        </template>

        <!-- S5 专属证据 -->
        <template v-if="submitDlg.form.stageCode === 'S5'">
          <el-divider content-position="left">S5 驻仓 P0 扫码核销凭证（必传）</el-divider>
          <el-form-item label="看仓核销码" required>
            <el-input v-model="submitDlg.form.showingCode" placeholder="驻仓P0现场扫码确认后的 SHOWING_CODE" />
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="submitDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="submitDlg.busy || submitDlg.uploading" @click="confirmSubmit">提交并计件</el-button>
      </template>
    </el-dialog>

    <!-- S6 首月定级补差操作台弹窗（阶段 B） -->
    <el-dialog v-model="s6Dlg.visible" title="S6 首月 30 天真实发货定级与 S1~S5 补差操作台" width="760px">
      <el-alert type="info" :closable="false" style="margin-bottom: 12px"
                title="小单(200~999单/日)发破冰奖500元；中单(1000~2999单/日)发800元+自动补差S1~S5差额；大单(≥3000单/日)发1000元+自动补差S1~S5差额。须园区主签、已缴保证金且实际出库满30天。" />
      <el-table :data="s6Dlg.candidates" v-loading="s6Dlg.loading" border stripe size="small" max-height="320" style="margin-bottom: 12px">
        <el-table-column prop="contractNo" label="合同编号" width="145" />
        <el-table-column prop="customerName" label="直营客户" min-width="140" />
        <el-table-column label="直营人员" width="125">
          <template #default="{ row }">{{ row.promoterName }}（{{ row.directGrade || '直营' }}）</template>
        </el-table-column>
        <el-table-column prop="startDate" label="起租/生效日" width="110" />
        <el-table-column label="S6状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="Number(row.s6Count) > 0 ? 'success' : 'warning'">
              {{ Number(row.s6Count) > 0 ? '已定级补差' : '待触发' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="120" align="center">
          <template #default="{ row }">
            <el-button link type="primary" size="small" :disabled="Number(row.s6Count) > 0"
                       :loading="s6Dlg.busyId === row.customerId" @click="triggerS6(row)">
              触发定级补差
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-alert v-if="s6Dlg.lastResult" type="success" :closable="false"
                :title="`定级结果：${s6Dlg.lastResult.tier || ''}（日均 ${s6Dlg.lastResult.firstMonthAvgDailyOrders || 0} 单）· 破冰奖 ¥${s6Dlg.lastResult.s6IceBreakBonus || 0} + 历史 S1~S5 补差 ¥${s6Dlg.lastResult.priorActionsTrueupDiffTotal || 0} = 合计 ¥${s6Dlg.lastResult.grandTotalAwarded || 0}`" />
      <template #footer>
        <el-button @click="s6Dlg.visible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 编辑 S1~S6 单价弹窗（阶段 B） -->
    <el-dialog v-model="ruleDlg.visible" :title="`编辑 ${ruleDlg.form.stageCode} 独立单价`" width="440px">
      <el-form label-width="145px" size="small">
        <el-form-item label="动作名称">{{ ruleDlg.form.stageName }}</el-form-item>
        <el-form-item label="小单先行 (元)" required>
          <el-input-number v-model="ruleDlg.form.smallPrice" :min="0" :precision="2" style="width: 100%" />
        </el-form-item>
        <el-form-item label="中单定级 (元)" required>
          <el-input-number v-model="ruleDlg.form.midPrice" :min="0" :precision="2" style="width: 100%" />
        </el-form-item>
        <el-form-item label="大单定级 (元)" required>
          <el-input-number v-model="ruleDlg.form.largePrice" :min="0" :precision="2" style="width: 100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ruleDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="ruleDlg.busy" @click="saveRulePrice">保存单价</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { marketingV3Api } from '@/api/marketingV3'
import { mktDirectStaffApi, mktCustomerApi } from '@/api/marketing'

const props = defineProps({
  embedded: { type: Boolean, default: false },
  initialCustomerId: { type: Number, default: null },
  initialPromoterId: { type: Number, default: null }
})

const S2_PROFILE_META = [
  { key: 'creditCode', label: '① 企业统一信用代码（选填，S4必填）', shortLabel: '① 信用代码', placeholder: '选填，S4 定制报价阶段必填' },
  { key: 'mainPlatformShop', label: '② 主营平台与店铺名', shortLabel: '② 平台店铺', placeholder: '如：抖音-某某旗舰店' },
  { key: 'dailyOrderVolume', label: '③ 日均单量', shortLabel: '③ 日均单量', placeholder: '如：1200单/日' },
  { key: 'skuCountAvgWeight', label: '④ SKU数与均重', shortLabel: '④ SKU与均重', placeholder: '如：80 SKU / 0.8kg' },
  { key: 'currentWarehouseArea', label: '⑤ 现有仓储与面积', shortLabel: '⑤ 现有仓储', placeholder: '如：白云自租仓 1500㎡' },
  { key: 'currentCostPerOrder', label: '⑥ 当前单票成本', shortLabel: '⑥ 当前成本', placeholder: '如：3.6元/单' },
  { key: 'painPoints', label: '⑦ 核心痛点', shortLabel: '⑦ 核心痛点', placeholder: '如：大促爆仓/错发率高' },
  { key: 'specialRequirements', label: '⑧ 特殊履约需求', shortLabel: '⑧ 特殊需求', placeholder: '如：温控/贴标/效期管理' },
  { key: 'expectedSwitchTime', label: '⑨ 预计切仓时间', shortLabel: '⑨ 切仓时间', placeholder: '如：下月初' },
  { key: 'decisionMakerWechat', label: '⑩ 决策人微信号', shortLabel: '⑩ 决策微信', placeholder: '真实决策人微信号' }
]

const bizMonth = ref(new Date().toISOString().slice(0, 7))
const activeTab = ref('records')
const loading = ref(false)
const loadError = ref('')
const rules = ref([])
const records = ref([])
const spotChecks = ref([])
const fraudRecoveries = ref([])
const ledgers = ref([])
const directOptions = ref([])
const directCustomers = ref([])
const filter = reactive({ stageCode: '', auditStatus: '', keyword: '' })

const dedupLoading = ref(false)
const dedupRows = ref([])
const dedupFilter = reactive({ stageCode: '', keyword: '', activeOnly: true })

const staffName = (id) => {
  if (!id) return '—'
  const hit = directOptions.value.find(o => Number(o.promoterId) === Number(id))
  return hit ? hit.label : `#${id}`
}

const zeroDupCount = computed(() => records.value.filter(r => r.auditStatus === 'ZERO_DUPLICATE').length)
const pendingAuditCount = computed(() => records.value.filter(r => r.auditStatus === 'PENDING_M_AUDIT').length)
const pendingSpotCount = computed(() => spotChecks.value.filter(s => s.checkStatus === 'PENDING').length)
const approvedTotal = computed(() =>
  records.value
    .filter(r => r.auditStatus === 'APPROVED')
    .reduce((sum, r) => sum + Number(r.basePaidAmount || 0) + Number(r.trueupDiffAmount || 0), 0)
    .toFixed(2)
)

const filteredRecords = computed(() => {
  const kw = (filter.keyword || '').trim().toLowerCase()
  return records.value.filter(r => {
    if (filter.stageCode && r.stageCode !== filter.stageCode) return false
    if (filter.auditStatus && r.auditStatus !== filter.auditStatus) return false
    if (kw) {
      const hay = `${r.customerName || ''} ${r.brandShopName || ''} ${r.contactPhone || ''} ${r.promoterId || ''} ${r.customerId || ''}`.toLowerCase()
      if (!hay.includes(kw)) return false
    }
    return true
  })
})

function statusLabel(st) {
  return {
    PENDING_M_AUDIT: '待经理48h审',
    APPROVED: '已通过',
    REJECTED: '已驳回',
    ZERO_DUPLICATE: '90天零元重复',
    FRAUD_VETOED: '造假一票否决'
  }[st] || st
}
function statusTag(st) {
  return {
    PENDING_M_AUDIT: 'warning',
    APPROVED: 'success',
    REJECTED: 'info',
    ZERO_DUPLICATE: 'info',
    FRAUD_VETOED: 'danger'
  }[st] || ''
}
function isLockActive(lockUntil) {
  if (!lockUntil) return false
  return new Date(String(lockUntil).replace(' ', 'T')).getTime() > Date.now()
}

async function loadMeta() {
  try { directOptions.value = (await mktDirectStaffApi.options()) || [] } catch { directOptions.value = [] }
  try {
    const res = await mktCustomerApi.page({ pageNo: 1, pageSize: 100, trackFilter: 'DIRECT' })
    directCustomers.value = res?.records || []
  } catch { directCustomers.value = [] }
}

async function loadAll() {
  loading.value = true
  loadError.value = ''
  try {
    const [rRules, rRecs, rSpots, rLedgers, rRecov] = await Promise.allSettled([
      marketingV3Api.actionRules(),
      marketingV3Api.actionRecords({ bizMonth: bizMonth.value }),
      marketingV3Api.actionSpotChecks({ bizMonth: bizMonth.value }),
      marketingV3Api.actionLedgers({ bizMonth: bizMonth.value }),
      marketingV3Api.actionFraudRecoveries(bizMonth.value)
    ])
    const unwrap = (res) => (res.status === 'fulfilled' ? (res.value?.data || res.value || []) : [])
    rules.value = unwrap(rRules)
    records.value = unwrap(rRecs)
    spotChecks.value = unwrap(rSpots)
    ledgers.value = unwrap(rLedgers)
    fraudRecoveries.value = unwrap(rRecov)
    const firstErr = [rRecs, rSpots, rLedgers].find(x => x.status === 'rejected')
    if (firstErr) {
      loadError.value = `部分接口受灰度开关保护暂未放行：${firstErr.reason?.message || '请确认 action-guard-enabled 已开启'}`
    }
  } finally {
    loading.value = false
  }
}

async function loadDedup() {
  dedupLoading.value = true
  try {
    const res = await marketingV3Api.actionDedup90d({
      stageCode: dedupFilter.stageCode || undefined,
      keyword: dedupFilter.keyword || undefined,
      activeOnly: dedupFilter.activeOnly
    })
    dedupRows.value = res?.data || res || []
  } finally {
    dedupLoading.value = false
  }
}
function onTabChange(name) {
  if (name === 'dedup') loadDedup()
}

// ---- 结构化证据预览抽屉（含在线播放录音与预览图片） ----
const evidenceDrawer = reactive({ visible: false, row: null, loadingFiles: false })
const previewUrls = reactive({})
const parsedEvidence = computed(() => {
  const raw = evidenceDrawer.row?.evidenceJson
  if (!raw) return null
  try { return JSON.parse(raw) } catch { return null }
})
const watermarkPreviewList = computed(() => {
  const arr = parsedEvidence.value?.watermarkPhotos
  if (!Array.isArray(arr)) return []
  return arr.map(r => previewUrls[r]).filter(Boolean)
})
const formattedEvidence = computed(() => {
  const raw = evidenceDrawer.row?.evidenceJson
  if (!raw) return '无附件证据'
  try { return JSON.stringify(JSON.parse(raw), null, 2) } catch { return String(raw) }
})
function clearPreviewUrls() {
  for (const k of Object.keys(previewUrls)) {
    try { URL.revokeObjectURL(previewUrls[k]) } catch {}
    delete previewUrls[k]
  }
}
async function loadEvidenceFilePreview(refStr) {
  if (!refStr || typeof refStr !== 'string' || !/^file:[1-9]\d*$/.test(refStr)) return
  if (previewUrls[refStr]) return
  const fileId = refStr.slice(5)
  try {
    const res = await marketingV3Api.fetchActionEvidenceBlob(fileId)
    const raw = res?.data instanceof Blob ? res.data : res
    if (!(raw instanceof Blob) || raw.type?.includes('application/json')) return
    previewUrls[refStr] = URL.createObjectURL(raw)
  } catch {
    // 加载失败时回退展示原始编号
  }
}
async function openEvidence(row) {
  clearPreviewUrls()
  evidenceDrawer.row = row
  evidenceDrawer.visible = true
  const ev = parsedEvidence.value
  if (!ev) return
  const refs = []
  if (ev.callRecording) refs.push(ev.callRecording)
  if (ev.wechatScreenshot) refs.push(ev.wechatScreenshot)
  if (ev.shopScreenshot) refs.push(ev.shopScreenshot)
  if (ev.auxEvidenceFile) refs.push(ev.auxEvidenceFile)
  if (ev.feedbackScreenshot) refs.push(ev.feedbackScreenshot)
  if (Array.isArray(ev.watermarkPhotos)) refs.push(...ev.watermarkPhotos)
  if (!refs.length) return
  evidenceDrawer.loadingFiles = true
  try {
    await Promise.allSettled(refs.map(loadEvidenceFilePreview))
  } finally {
    evidenceDrawer.loadingFiles = false
  }
}

// ---- 提报 S1~S5 动作弹窗（含全阶段证据） ----
function emptyEvidence() {
  return {
    callDurationSec: 90,
    callRecording: '',
    profile: {
      creditCode: '', mainPlatformShop: '', dailyOrderVolume: '', skuCountAvgWeight: '', currentWarehouseArea: '',
      currentCostPerOrder: '', painPoints: '', specialRequirements: '', expectedSwitchTime: '', decisionMakerWechat: ''
    },
    wechatScreenshot: '',
    shopScreenshot: '',
    deviceLocation: { longitude: null, latitude: null, recordedAt: '' },
    watermarkPhotos: [],
    auxEvidenceFile: '',
    quoteSummary: ''
  }
}
const submitDlg = reactive({
  visible: false,
  busy: false,
  uploading: false,
  form: { promoterId: null, customerId: null, stageCode: 'S1', customerName: '', brandShopName: '', creditCode: '', contactPhone: '', showingCode: '' },
  evidence: emptyEvidence()
})
function openSubmitDialog(prefillCustomerId = null, prefillPromoterId = null) {
  const defaultPromoter = prefillPromoterId || props.initialPromoterId || directOptions.value[0]?.promoterId || null
  submitDlg.form = {
    promoterId: defaultPromoter,
    customerId: prefillCustomerId || props.initialCustomerId || null,
    stageCode: 'S1',
    customerName: '',
    brandShopName: '',
    creditCode: '',
    contactPhone: '',
    showingCode: ''
  }
  submitDlg.evidence = emptyEvidence()
  if (submitDlg.form.customerId) onSelectCustomer(submitDlg.form.customerId)
  submitDlg.visible = true
}
function onSelectCustomer(cid) {
  const c = directCustomers.value.find(x => Number(x.id) === Number(cid))
  if (!c) return
  submitDlg.form.customerName = c.name || ''
  submitDlg.form.brandShopName = c.brandName || ''
  submitDlg.form.contactPhone = c.phone || ''
  if (c.referrerId) submitDlg.form.promoterId = Number(c.referrerId)
}
async function handleDragUpload(opt, kind, field, isMulti = false) {
  const file = opt?.file
  if (!file) return
  if (!submitDlg.form.promoterId) {
    ElMessage.warning('请先选择提交人（证据文件归属本人）')
    return
  }
  submitDlg.uploading = true
  try {
    const fd = new FormData()
    fd.append('file', file)
    fd.append('kind', kind)
    fd.append('promoterId', String(submitDlg.form.promoterId))
    const res = await marketingV3Api.uploadActionEvidence(fd)
    const d = res?.data || res || {}
    if (d.reference) {
      if (isMulti) {
        submitDlg.evidence[field] = [...(submitDlg.evidence[field] || []), d.reference]
      } else {
        submitDlg.evidence[field] = d.reference
      }
      ElMessage.success(`上传成功（${d.reference}）`)
    }
  } finally {
    submitDlg.uploading = false
  }
}
function getBrowserLocation() {
  if (!navigator?.geolocation) return ElMessage.warning('当前浏览器不支持定位，请手动输入经纬度')
  navigator.geolocation.getCurrentPosition(
    (pos) => {
      submitDlg.evidence.deviceLocation.longitude = Number(pos.coords.longitude.toFixed(6))
      submitDlg.evidence.deviceLocation.latitude = Number(pos.coords.latitude.toFixed(6))
      submitDlg.evidence.deviceLocation.recordedAt = new Date().toISOString()
      ElMessage.success('已获取实时定位')
    },
    () => ElMessage.warning('定位授权失败，请手动输入经纬度')
  )
}
function buildStageEvidence(stage) {
  const ev = submitDlg.evidence
  if (stage === 'S1') {
    return { source: 'pc_action_center', callDurationSec: Number(ev.callDurationSec || 0), callRecording: ev.callRecording }
  }
  if (stage === 'S2') {
    return { source: 'pc_action_center', profile: { ...ev.profile }, wechatScreenshot: ev.wechatScreenshot, shopScreenshot: ev.shopScreenshot }
  }
  if (stage === 'S3') {
    return {
      source: 'pc_action_center',
      deviceLocation: {
        longitude: ev.deviceLocation.longitude,
        latitude: ev.deviceLocation.latitude,
        recordedAt: ev.deviceLocation.recordedAt || new Date().toISOString()
      },
      watermarkPhotos: ev.watermarkPhotos,
      auxEvidenceFile: ev.auxEvidenceFile
    }
  }
  if (stage === 'S4') {
    return { source: 'pc_action_center', creditCode: submitDlg.form.creditCode?.trim().toUpperCase() || '', quoteSummary: ev.quoteSummary }
  }
  return { source: 'pc_action_center' }
}
async function confirmSubmit() {
  if (!submitDlg.form.promoterId) return ElMessage.warning('请选择提交人')
  if (!submitDlg.form.customerName?.trim() || !submitDlg.form.contactPhone?.trim()) {
    return ElMessage.warning('请填写客户名称与决策人电话')
  }
  if (submitDlg.form.stageCode === 'S4' && !submitDlg.form.creditCode?.trim()) {
    return ElMessage.warning('S4 定制报价与比价阶段须填写 18 位统一社会信用代码')
  }
  submitDlg.busy = true
  try {
    const payload = {
      ...submitDlg.form,
      evidence: buildStageEvidence(submitDlg.form.stageCode)
    }
    const res = await marketingV3Api.submitAction(payload)
    const rec = res?.data || res || {}
    ElMessage.success(`提报成功（#${rec.id || ''}，小单先行 ¥${rec.basePaidAmount ?? 0}）`)
    submitDlg.visible = false
    await loadAll()
  } finally {
    submitDlg.busy = false
  }
}

// ---- S6 首月定级补差弹窗 ----
const s6Dlg = reactive({ visible: false, loading: false, busyId: null, candidates: [], lastResult: null })
async function openS6Dialog() {
  s6Dlg.visible = true
  s6Dlg.lastResult = null
  s6Dlg.loading = true
  try {
    const res = await marketingV3Api.s6Candidates()
    s6Dlg.candidates = res?.data || res || []
  } finally {
    s6Dlg.loading = false
  }
}
async function triggerS6(row) {
  s6Dlg.busyId = row.customerId
  try {
    const res = await marketingV3Api.s6TrueUp({ customerId: row.customerId, promoterId: row.promoterId })
    const d = res?.data || res || {}
    s6Dlg.lastResult = d
    if (d.qualified === false) ElMessage.warning(d.reason || '未达首月 200 单/日门槛')
    else if (d.alreadyRecorded) ElMessage.info('该客户已完成 S6 定级补差，不可重复触发')
    else ElMessage.success(`S6 定级补差成功：${d.tier}，合计发放 ¥${d.grandTotalAwarded}`)
    await openS6Dialog()
    await loadAll()
  } finally {
    s6Dlg.busyId = null
  }
}

// ---- 编辑 S1~S6 单价 ----
const ruleDlg = reactive({ visible: false, busy: false, form: { stageCode: '', stageName: '', smallPrice: 0, midPrice: 0, largePrice: 0 } })
function openEditRule(row) {
  ruleDlg.form = {
    stageCode: row.stageCode,
    stageName: row.stageName,
    smallPrice: Number(row.smallPrice || 0),
    midPrice: Number(row.midPrice || 0),
    largePrice: Number(row.largePrice || 0)
  }
  ruleDlg.visible = true
}
async function saveRulePrice() {
  ruleDlg.busy = true
  try {
    await marketingV3Api.updateActionRule(ruleDlg.form.stageCode, {
      smallPrice: ruleDlg.form.smallPrice,
      midPrice: ruleDlg.form.midPrice,
      largePrice: ruleDlg.form.largePrice
    })
    ElMessage.success(`已更新 ${ruleDlg.form.stageCode} 独立单价`)
    ruleDlg.visible = false
    await loadAll()
  } finally {
    ruleDlg.busy = false
  }
}

async function doAudit(row, approve) {
  try {
    await marketingV3Api.auditAction(row.id, { approve, note: approve ? '经理48h审核通过' : '证据不足驳回' })
    ElMessage.success(approve ? '已审核通过' : '已驳回')
    await loadAll()
  } catch (e) {
    ElMessage.error(e?.message || '审核操作未执行')
  }
}

async function runSampleSpotChecks() {
  try {
    const res = await marketingV3Api.sampleSpotChecks(bizMonth.value)
    const d = res?.data || res || {}
    ElMessage.success(`15% 抽查池抽取完成，新增 ${d.sampledCount ?? 0} 条待抽查工单`)
    await loadAll()
  } catch (e) {
    ElMessage.error(e?.message || '抽查池抽取失败')
  }
}

async function doResolveSpot(row, verifiedReal) {
  try {
    await marketingV3Api.resolveSpotCheck(row.id, {
      verifiedReal,
      checkerName: '运营稽核',
      note: verifiedReal ? '电话核实真实有效' : '查实虚假动作，触发一票否决与M 2倍倒扣'
    })
    ElMessage.success(verifiedReal ? '已核定真实有效' : '已触发造假一票否决')
    await loadAll()
  } catch (e) {
    ElMessage.error(e?.message || '抽查定性失败')
  }
}

async function runLockDay5() {
  try {
    const res = await marketingV3Api.lockActionLedgers(bizMonth.value)
    const d = res?.data || res || {}
    ElMessage.success(`已完成 ${bizMonth.value} 5日锁单（涉及 ${d.staffCount ?? 0} 人，入队知人 ${d.enqueuedOutbox ?? 0} 条）`)
    await loadAll()
  } catch (e) {
    ElMessage.error(e?.message || '5日锁单失败')
  }
}

async function doUnfreezeLedger(row) {
  let reason = ''
  try {
    const { value } = await ElMessageBox.prompt('请填写运营总监解冻理由（写入审计日志）', '运营总监解冻转化率熔断', {
      inputPattern: /\S+/,
      inputErrorMessage: '解冻原因不能为空'
    })
    reason = value.trim()
  } catch {
    return
  }
  try {
    await marketingV3Api.unfreezeActionLedger(row.id, reason)
    ElMessage.success('已解除转化率熔断并写入审计日志')
    await loadAll()
  } catch (e) {
    ElMessage.error(e?.message || '解冻失败')
  }
}

async function exportPayslips() {
  try {
    const res = await marketingV3Api.exportActionPayslips(bizMonth.value)
    const raw = res?.data instanceof Blob ? res.data : res
    const url = URL.createObjectURL(raw instanceof Blob ? raw : new Blob([raw], { type: 'text/csv;charset=utf-8;' }))
    const a = document.createElement('a')
    a.href = url
    a.download = `直营动作计件工资表-${bizMonth.value}.csv`
    a.click()
    URL.revokeObjectURL(url)
    ElMessage.success('已导出动作工资表')
  } catch (e) {
    ElMessage.error(e?.message || '导出失败（请先完成 5 日锁单）')
  }
}

onMounted(async () => {
  await Promise.all([loadMeta(), loadAll()])
  if (props.initialCustomerId) {
    filter.keyword = String(props.initialCustomerId)
    openSubmitDialog(props.initialCustomerId, props.initialPromoterId)
  }
})
watch(() => props.initialCustomerId, (cid) => {
  if (cid) {
    filter.keyword = String(cid)
    openSubmitDialog(cid, props.initialPromoterId)
  }
})
</script>

<style scoped>
.action-center { display: flex; flex-direction: column; gap: 14px; }
.header-bar { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: 12px; background: #fff; padding: 16px 20px; border-radius: 10px; border: 1px solid #e2e8f0; }
.page-title { margin: 0 0 4px; font-size: 18px; color: #0f172a; }
.page-sub { margin: 0; font-size: 12px; color: #64748b; }
.header-actions { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.kpi-card { background: #fff; padding: 14px 16px; border-radius: 10px; border: 1px solid #e2e8f0; }
.kpi-label { font-size: 12px; color: #64748b; }
.kpi-val { font-size: 24px; font-weight: 700; color: #0f172a; margin: 4px 0; }
.kpi-val.warning { color: #d97706; }
.kpi-val.success { color: #16a34a; }
.kpi-val.danger { color: #dc2626; }
.unit { font-size: 13px; font-weight: 400; color: #64748b; }
.kpi-sub { font-size: 12px; color: #94a3b8; }
.main-tabs { background: #fff; padding: 14px 18px; border-radius: 10px; border: 1px solid #e2e8f0; }
.filter-bar { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-bottom: 12px; }
.sub-note { font-size: 12px; color: #94a3b8; }
.ev-title { margin: 8px 0; font-size: 14px; color: #0f172a; }
.ev-thumb { width: 110px; height: 110px; border-radius: 6px; border: 1px solid #e2e8f0; cursor: pointer; }
.ev-thumb-list { display: flex; gap: 8px; flex-wrap: wrap; }
.compact-drag-upload { width: 100%; }
.compact-drag-upload :deep(.el-upload-dragger) { padding: 14px 12px; }
.drag-tip { font-size: 13px; color: #334155; }
.drag-tip em { color: #4f46e5; font-style: normal; font-weight: 500; }
.upload-ok { font-size: 12px; color: #16a34a; margin-top: 4px; }
.evidence-pre { background: #f8fafc; border: 1px solid #e2e8f0; padding: 12px; border-radius: 8px; font-size: 12px; overflow-x: auto; white-space: pre-wrap; word-break: break-all; }
</style>
