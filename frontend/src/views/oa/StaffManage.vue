<template>
  <div class="page-container staff-page">
    <!-- 顶部主视图切换：员工信息 / 排班表 -->
    <div class="top-bar">
      <div class="top-left">
        <h3 class="mod-title">员工管理</h3>
        <el-radio-group v-model="activeTab" size="default" @change="onTabChange">
          <el-radio-button value="staff">员工信息</el-radio-button>
          <el-radio-button value="roster">排班表</el-radio-button>
        </el-radio-group>
      </div>
      <div class="top-right">
        <span class="rule-badge">档案集中管理 · 身份证加密留存与预览 · 周排班矩阵</span>
      </div>
    </div>

    <!-- ==================== Tab 1：员工信息 ==================== -->
    <template v-if="activeTab === 'staff'">
      <div class="kpi-strip">
        <div class="kpi-card"><span>在册员工总数</span><strong>{{ staffList.length }}</strong></div>
        <div class="kpi-card ok"><span>在职人员</span><strong>{{ onDutyCount }}</strong></div>
        <div class="kpi-card warn"><span>外包 / 临时人员</span><strong>{{ outsourceCount }}</strong></div>
        <div class="kpi-card"><span>身份证件双面齐全</span><strong>{{ idCardReadyCount }} / {{ staffList.length }}</strong></div>
      </div>

      <div class="filter-bar">
        <div class="f-left">
          <el-input
            v-model="staffFilter.keyword"
            placeholder="搜索姓名 / 手机号 / 工号 / 身份证号 / 单位"
            clearable
            size="small"
            style="width: 260px"
            @keyup.enter="loadStaff"
            @clear="loadStaff"
          />
          <el-select v-model="staffFilter.unitName" placeholder="全部单位" clearable filterable size="small" style="width: 170px" @change="loadStaff">
            <el-option v-for="u in unitOptions" :key="u" :label="u" :value="u" />
          </el-select>
          <el-select v-model="staffFilter.workStatus" placeholder="全部状态" clearable size="small" style="width: 120px" @change="loadStaff">
            <el-option label="在职" value="ON_DUTY" />
            <el-option label="请假" value="LEAVE" />
            <el-option label="离职" value="RESIGNED" />
          </el-select>
          <el-button size="small" @click="loadStaff">查询</el-button>
        </div>
        <div class="f-right">
          <el-button size="small" type="primary" @click="openStaffDialog(null)">
            <el-icon><Plus /></el-icon>新增员工
          </el-button>
        </div>
      </div>

      <div class="table-card" v-loading="staffLoading">
        <!-- 手机端卡片流 -->
        <div v-if="isMobile" class="mobile-staff-list">
          <div v-for="row in staffList" :key="row.id" class="m-staff-card">
            <div class="ms-head">
              <div>
                <strong>{{ row.name }}</strong>
                <span class="muted" style="margin-left: 6px">{{ row.staffNo || '-' }}</span>
              </div>
              <el-tag :type="statusTagType(row.workStatus)" size="small">{{ statusLabel(row.workStatus) }}</el-tag>
            </div>
            <div class="ms-line"><span>单位：</span>{{ row.unitName || '-' }}</div>
            <div class="ms-line"><span>岗位：</span>{{ row.position || '-' }} <span v-if="row.department" class="muted">({{ row.department }})</span></div>
            <div class="ms-line"><span>手机：</span>{{ row.phone || '-' }}</div>
            <div class="ms-line"><span>身份证：</span>{{ maskIdCard(row.idCardNo) }}</div>
            <div class="ms-actions">
              <el-button size="small" plain type="primary" :disabled="!hasIdPhotos(row)" @click="openIdPreview(row)">预览证件</el-button>
              <el-button size="small" plain @click="openStaffDialog(row)">编辑</el-button>
              <el-popconfirm title="确认删除该员工及排班记录？" @confirm="removeStaff(row.id)">
                <template #reference><el-button size="small" type="danger" plain>删除</el-button></template>
              </el-popconfirm>
            </div>
          </div>
        </div>

        <!-- PC 端表格 -->
        <el-table v-else :data="staffList" border stripe>
          <el-table-column prop="staffNo" label="工号" width="105" />
          <el-table-column label="姓名" width="120">
            <template #default="{ row }">
              <div><strong>{{ row.name }}</strong></div>
              <div class="muted">{{ row.gender || '-' }} · {{ employmentLabel(row.employmentType) }}</div>
            </template>
          </el-table-column>
          <el-table-column prop="unitName" label="单位名称" min-width="170" show-overflow-tooltip />
          <el-table-column label="岗位 / 部门" min-width="145">
            <template #default="{ row }">
              <div>{{ row.position || '-' }}</div>
              <div class="muted">{{ row.department || '-' }}</div>
            </template>
          </el-table-column>
          <el-table-column prop="phone" label="手机号" width="130" />
          <el-table-column label="身份证号" width="185">
            <template #default="{ row }">
              <div class="id-cell">
                <span>{{ revealedIds[row.id] ? (row.idCardNo || '-') : maskIdCard(row.idCardNo) }}</span>
                <el-button
                  v-if="row.idCardNo"
                  link
                  type="primary"
                  size="small"
                  @click="revealedIds[row.id] = !revealedIds[row.id]"
                >
                  {{ revealedIds[row.id] ? '隐藏' : '查看' }}
                </el-button>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="身份证照片" width="150" align="center">
            <template #default="{ row }">
              <div class="id-photo-badges">
                <el-tag :type="row.idCardFrontFileId ? 'success' : 'info'" size="small" effect="plain">
                  {{ row.idCardFrontFileId ? '人像面✓' : '缺正面' }}
                </el-tag>
                <el-tag :type="row.idCardBackFileId ? 'success' : 'info'" size="small" effect="plain">
                  {{ row.idCardBackFileId ? '国徽面✓' : '缺反面' }}
                </el-tag>
              </div>
              <el-button
                v-if="hasIdPhotos(row)"
                link
                type="primary"
                size="small"
                style="margin-top: 2px"
                @click="openIdPreview(row)"
              >
                预览证件照
              </el-button>
            </template>
          </el-table-column>
          <el-table-column label="在职状态" width="90" align="center">
            <template #default="{ row }">
              <el-tag :type="statusTagType(row.workStatus)" size="small">{{ statusLabel(row.workStatus) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="entryDate" label="入职日期" width="110" />
          <el-table-column label="操作" width="140" fixed="right" align="center">
            <template #default="{ row }">
              <el-button link type="primary" @click="openStaffDialog(row)">编辑</el-button>
              <el-popconfirm title="确认删除该员工及关联排班？" @confirm="removeStaff(row.id)">
                <template #reference><el-button link type="danger">删除</el-button></template>
              </el-popconfirm>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="!staffLoading && !staffList.length" class="empty-box">
          暂无符合条件的员工信息，点击右上角「新增员工」录入。
        </div>
      </div>
    </template>

    <!-- ==================== Tab 2：排班表 ==================== -->
    <template v-else>
      <div class="filter-bar">
        <div class="f-left">
          <el-button-group size="small">
            <el-button @click="shiftWeek(-7)">上一周</el-button>
            <el-button @click="resetToThisWeek">本周</el-button>
            <el-button @click="shiftWeek(7)">下一周</el-button>
          </el-button-group>
          <span class="week-range-pill">{{ weekDays[0]?.dateStr }} 至 {{ weekDays[6]?.dateStr }}</span>
          <el-select v-model="rosterFilter.unitName" placeholder="全部单位" clearable filterable size="small" style="width: 160px" @change="loadRoster">
            <el-option v-for="u in unitOptions" :key="u" :label="u" :value="u" />
          </el-select>
          <el-input
            v-model="rosterFilter.keyword"
            placeholder="筛选姓名 / 岗位"
            clearable
            size="small"
            style="width: 160px"
            @keyup.enter="loadRoster"
            @clear="loadRoster"
          />
        </div>
        <div class="f-right">
          <el-button size="small" type="primary" plain @click="openBatchDialog">批量排班</el-button>
          <el-button size="small" @click="copyPrevWeek">复制上周排班</el-button>
          <el-button size="small" @click="exportRosterCsv">导出排班表</el-button>
        </div>
      </div>

      <!-- 班次图例 -->
      <div class="shift-legend">
        <span v-for="p in shiftPresets" :key="p.code" class="legend-item">
          <span class="shift-dot" :class="`sc-${p.code}`"></span>
          {{ p.name }}<span v-if="p.time" class="muted">({{ p.time }})</span>
        </span>
        <span class="muted" style="margin-left: auto">提示：点击任意排班格即可快速设置或调整班次</span>
      </div>

      <div class="table-card roster-card" v-loading="rosterLoading">
        <div class="roster-scroll">
          <table class="roster-table">
            <thead>
              <tr>
                <th class="sticky-col">员工 / 单位 / 岗位</th>
                <th v-for="d in weekDays" :key="d.dateStr" :class="{ today: d.isToday }">
                  <div class="th-dow">{{ d.dowLabel }}</div>
                  <div class="th-date">{{ d.shortDate }}</div>
                </th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="st in rosterStaff" :key="st.id">
                <td class="sticky-col staff-cell">
                  <div class="sc-name">{{ st.name }} <span class="muted">{{ st.position || '' }}</span></div>
                  <div class="sc-unit">{{ st.unitName || '未填单位' }}</div>
                </td>
                <td
                  v-for="d in weekDays"
                  :key="d.dateStr"
                  class="shift-cell"
                  :class="{ today: d.isToday }"
                  @click="openCellShiftDialog(st, d.dateStr)"
                >
                  <template v-if="shiftAt(st.id, d.dateStr)">
                    <div class="shift-pill" :class="`sc-${shiftAt(st.id, d.dateStr).shiftCode}`">
                      <div class="sp-name">{{ shiftAt(st.id, d.dateStr).shiftName }}</div>
                      <div v-if="shiftAt(st.id, d.dateStr).startTime" class="sp-time">
                        {{ shiftAt(st.id, d.dateStr).startTime }}-{{ shiftAt(st.id, d.dateStr).endTime }}
                      </div>
                      <div v-if="shiftAt(st.id, d.dateStr).postArea" class="sp-area">
                        {{ shiftAt(st.id, d.dateStr).postArea }}
                      </div>
                    </div>
                  </template>
                  <span v-else class="cell-add">+ 排班</span>
                </td>
              </tr>
              <tr v-if="!rosterLoading && !rosterStaff.length">
                <td :colspan="8" class="empty-td">暂无在职员工，请先在「员工信息」中添加员工</td>
              </tr>
            </tbody>
            <tfoot v-if="rosterStaff.length">
              <tr>
                <td class="sticky-col foot-label">每日在岗统计</td>
                <td v-for="d in weekDays" :key="d.dateStr" class="foot-cell" :class="{ today: d.isToday }">
                  在岗 <strong>{{ dutyCountOnDate(d.dateStr) }}</strong> 人
                </td>
              </tr>
            </tfoot>
          </table>
        </div>
      </div>
    </template>

    <!-- ==================== 新增/编辑员工弹窗（含身份证双面上传与预览） ==================== -->
    <el-dialog
      v-model="staffDlg.visible"
      :title="staffDlg.form.id ? '编辑员工信息' : '新增员工信息'"
      :width="isMobile ? '96vw' : '760px'"
      top="4vh"
      destroy-on-close
    >
      <el-form :model="staffDlg.form" label-width="96px" size="small">
        <el-row :gutter="12">
          <el-col :xs="24" :sm="12">
            <el-form-item label="姓名" required><el-input v-model="staffDlg.form.name" placeholder="请输入员工姓名" /></el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="工号"><el-input v-model="staffDlg.form.staffNo" placeholder="留空自动生成，如 YG001" /></el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="单位名称" required>
              <el-select
                v-model="staffDlg.form.unitName"
                filterable
                allow-create
                default-first-option
                placeholder="选择或输入所属单位名称"
                style="width: 100%"
              >
                <el-option v-for="u in unitOptions" :key="u" :label="u" :value="u" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="岗位" required><el-input v-model="staffDlg.form.position" placeholder="如：保安队长 / 工程主管 / 保洁员" /></el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="部门 / 班组"><el-input v-model="staffDlg.form.department" placeholder="如：安保部 / 工程部" /></el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="手机号" required><el-input v-model="staffDlg.form.phone" placeholder="11位手机号码" /></el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="性别">
              <el-radio-group v-model="staffDlg.form.gender">
                <el-radio value="男">男</el-radio>
                <el-radio value="女">女</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="用工类型">
              <el-select v-model="staffDlg.form.employmentType" style="width: 100%">
                <el-option label="全职" value="FULL_TIME" />
                <el-option label="外包服务" value="OUTSOURCE" />
                <el-option label="临时/兼职" value="TEMP" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="入职日期">
              <el-date-picker v-model="staffDlg.form.entryDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="在职状态">
              <el-select v-model="staffDlg.form.workStatus" style="width: 100%">
                <el-option label="在职" value="ON_DUTY" />
                <el-option label="请假" value="LEAVE" />
                <el-option label="离职" value="RESIGNED" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="紧急联系人"><el-input v-model="staffDlg.form.emergencyContact" placeholder="姓名及关系" /></el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="紧急电话"><el-input v-model="staffDlg.form.emergencyPhone" placeholder="紧急联系电话" /></el-form-item>
          </el-col>

          <el-col :span="24">
            <el-form-item label="身份证号">
              <el-input v-model="staffDlg.form.idCardNo" maxlength="18" placeholder="请输入18位身份证号码" />
            </el-form-item>
          </el-col>

          <!-- 身份证人像面 & 国徽面上传与实时预览 -->
          <el-col :xs="24" :sm="12">
            <el-form-item label="身份证人像面">
              <div class="id-upload-box">
                <div v-if="staffDlg.form.idCardFrontFileId" class="id-thumb-wrap">
                  <img
                    v-if="blobUrls[staffDlg.form.idCardFrontFileId]"
                    :src="blobUrls[staffDlg.form.idCardFrontFileId]"
                    alt="身份证人像面"
                    @click="previewSingleFile(staffDlg.form.idCardFrontFileId, '身份证人像面')"
                  />
                  <span v-else class="muted">加载中...</span>
                  <div class="id-thumb-ops">
                    <el-button link type="primary" size="small" @click="previewSingleFile(staffDlg.form.idCardFrontFileId, '身份证人像面')">预览</el-button>
                    <el-button link type="danger" size="small" @click="clearIdPhoto('front')">移除</el-button>
                  </div>
                </div>
                <el-upload
                  v-else
                  :show-file-list="false"
                  accept="image/*"
                  :http-request="(opt) => uploadIdCard(opt, 'front')"
                  drag
                  class="id-dragger"
                >
                  <div class="upload-tip">点击或拖拽上传 <strong>人像面</strong></div>
                </el-upload>
              </div>
            </el-form-item>
          </el-col>

          <el-col :xs="24" :sm="12">
            <el-form-item label="身份证国徽面">
              <div class="id-upload-box">
                <div v-if="staffDlg.form.idCardBackFileId" class="id-thumb-wrap">
                  <img
                    v-if="blobUrls[staffDlg.form.idCardBackFileId]"
                    :src="blobUrls[staffDlg.form.idCardBackFileId]"
                    alt="身份证国徽面"
                    @click="previewSingleFile(staffDlg.form.idCardBackFileId, '身份证国徽面')"
                  />
                  <span v-else class="muted">加载中...</span>
                  <div class="id-thumb-ops">
                    <el-button link type="primary" size="small" @click="previewSingleFile(staffDlg.form.idCardBackFileId, '身份证国徽面')">预览</el-button>
                    <el-button link type="danger" size="small" @click="clearIdPhoto('back')">移除</el-button>
                  </div>
                </div>
                <el-upload
                  v-else
                  :show-file-list="false"
                  accept="image/*"
                  :http-request="(opt) => uploadIdCard(opt, 'back')"
                  drag
                  class="id-dragger"
                >
                  <div class="upload-tip">点击或拖拽上传 <strong>国徽面</strong></div>
                </el-upload>
              </div>
            </el-form-item>
          </el-col>

          <el-col :span="24">
            <el-form-item label="备注">
              <el-input v-model="staffDlg.form.remark" type="textarea" :rows="2" placeholder="可选：持证情况、合同到期提醒等" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="staffDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="staffDlg.saving" @click="saveStaff">保存员工信息</el-button>
      </template>
    </el-dialog>

    <!-- ==================== 身份证双面大图预览弹窗 ==================== -->
    <el-dialog v-model="idPreview.visible" :title="idPreview.title" :width="isMobile ? '94vw' : '760px'" append-to-body>
      <div v-if="idPreview.idCardNo" class="preview-meta">身份证号：<strong>{{ idPreview.idCardNo }}</strong></div>
      <div class="preview-grid">
        <div v-if="idPreview.frontId" class="preview-card">
          <div class="pc-label">人像面</div>
          <img v-if="blobUrls[idPreview.frontId]" :src="blobUrls[idPreview.frontId]" alt="身份证人像面" />
          <div v-else class="muted">加载中...</div>
        </div>
        <div v-if="idPreview.backId" class="preview-card">
          <div class="pc-label">国徽面</div>
          <img v-if="blobUrls[idPreview.backId]" :src="blobUrls[idPreview.backId]" alt="身份证国徽面" />
          <div v-else class="muted">加载中...</div>
        </div>
      </div>
    </el-dialog>

    <!-- ==================== 单个排班格编辑弹窗 ==================== -->
    <el-dialog v-model="cellDlg.visible" :title="`排班设置 · ${cellDlg.staffName} (${cellDlg.shiftDate})`" :width="isMobile ? '94vw' : '460px'" append-to-body>
      <el-form :model="cellDlg" label-width="82px" size="small">
        <el-form-item label="选择班次">
          <div class="preset-btns">
            <el-button
              v-for="p in shiftPresets"
              :key="p.code"
              size="small"
              :type="cellDlg.shiftCode === p.code ? 'primary' : 'default'"
              @click="pickPreset(cellDlg, p)"
            >
              {{ p.name }}
            </el-button>
          </div>
        </el-form-item>
        <el-row :gutter="8" v-if="cellDlg.shiftCode && cellDlg.shiftCode !== 'REST' && cellDlg.shiftCode !== 'LEAVE'">
          <el-col :span="12"><el-form-item label="上班时间"><el-input v-model="cellDlg.startTime" placeholder="08:30" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="下班时间"><el-input v-model="cellDlg.endTime" placeholder="17:30" /></el-form-item></el-col>
        </el-row>
        <el-form-item label="执勤点位"><el-input v-model="cellDlg.postArea" placeholder="如：1号岗亭 / 配电房 / 园区主干道" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="cellDlg.remark" placeholder="可选" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button type="danger" plain @click="clearCellShift">清空当日排班</el-button>
        <el-button @click="cellDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="cellDlg.saving" @click="saveCellShift">保存排班</el-button>
      </template>
    </el-dialog>

    <!-- ==================== 批量排班弹窗 ==================== -->
    <el-dialog v-model="batchDlg.visible" title="批量排班" :width="isMobile ? '94vw' : '540px'" append-to-body>
      <el-form :model="batchDlg" label-width="88px" size="small">
        <el-form-item label="选择员工" required>
          <el-select v-model="batchDlg.staffIds" multiple filterable placeholder="可多选员工" style="width: 100%">
            <el-option v-for="s in rosterStaff" :key="s.id" :label="`${s.name}（${s.unitName || '-'} · ${s.position || '-'}）`" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="日期范围" required>
          <el-date-picker
            v-model="batchDlg.dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            range-separator="至"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="班次" required>
          <el-select v-model="batchDlg.shiftCode" style="width: 100%" @change="onBatchPresetChange">
            <el-option v-for="p in shiftPresets" :key="p.code" :label="p.time ? `${p.name} (${p.time})` : p.name" :value="p.code" />
          </el-select>
        </el-form-item>
        <el-form-item label="执勤点位"><el-input v-model="batchDlg.postArea" placeholder="可选，如：东门岗亭" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="batchDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="batchDlg.saving" @click="submitBatchShifts">确认批量排班</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { parkStaffApi } from '@/api/oa'
import { fileApi } from '@/api/file'

const activeTab = ref('staff')
const isMobile = ref(typeof window !== 'undefined' ? window.innerWidth <= 768 : false)
function updateMobile() { isMobile.value = window.innerWidth <= 768 }

// ---- 鉴权图片 Blob 缓存 ----
const blobUrls = reactive({})
async function ensureBlob(fileId) {
  if (!fileId || blobUrls[fileId]) return
  try {
    const res = await fileApi.download(fileId)
    blobUrls[fileId] = URL.createObjectURL(res.data)
  } catch { /* ignore */ }
}

// ---- 员工信息 ----
const staffLoading = ref(false)
const staffList = ref([])
const revealedIds = reactive({})
const staffFilter = reactive({ keyword: '', unitName: '', workStatus: '' })

const onDutyCount = computed(() => staffList.value.filter(s => s.workStatus === 'ON_DUTY').length)
const outsourceCount = computed(() => staffList.value.filter(s => s.employmentType !== 'FULL_TIME').length)
const idCardReadyCount = computed(() => staffList.value.filter(s => s.idCardFrontFileId && s.idCardBackFileId).length)
const unitOptions = computed(() => [...new Set(staffList.value.map(s => s.unitName).filter(Boolean))])

function maskIdCard(no) {
  if (!no) return '-'
  if (no.length < 10) return no
  return `${no.slice(0, 4)}**********${no.slice(-4)}`
}
function statusLabel(st) {
  return { ON_DUTY: '在职', LEAVE: '请假', RESIGNED: '离职' }[st] || st || '在职'
}
function statusTagType(st) {
  return { ON_DUTY: 'success', LEAVE: 'warning', RESIGNED: 'info' }[st] || 'info'
}
function employmentLabel(t) {
  return { FULL_TIME: '全职', OUTSOURCE: '外包', TEMP: '临时' }[t] || '全职'
}
function hasIdPhotos(row) {
  return !!(row?.idCardFrontFileId || row?.idCardBackFileId)
}

async function loadStaff() {
  staffLoading.value = true
  try {
    staffList.value = (await parkStaffApi.list({
      keyword: staffFilter.keyword || undefined,
      unitName: staffFilter.unitName || undefined,
      workStatus: staffFilter.workStatus || undefined
    })) || []
  } finally {
    staffLoading.value = false
  }
}

const staffDlg = reactive({ visible: false, saving: false, form: {} })
function openStaffDialog(row) {
  if (row) {
    staffDlg.form = { ...row }
    if (row.idCardFrontFileId) ensureBlob(row.idCardFrontFileId)
    if (row.idCardBackFileId) ensureBlob(row.idCardBackFileId)
  } else {
    staffDlg.form = {
      id: null, staffNo: '', name: '', gender: '男', unitName: '', department: '',
      position: '', phone: '', emergencyContact: '', emergencyPhone: '',
      idCardNo: '', idCardFrontFileId: null, idCardFrontUrl: '',
      idCardBackFileId: null, idCardBackUrl: '', entryDate: '',
      employmentType: 'FULL_TIME', workStatus: 'ON_DUTY', remark: ''
    }
  }
  staffDlg.visible = true
}

async function uploadIdCard(option, side) {
  const file = option.file
  if (!file.type.startsWith('image/')) {
    return ElMessage.warning('请上传 JPG / PNG 等图片格式证件照')
  }
  if (file.size > 10 * 1024 * 1024) {
    return ElMessage.warning('图片大小不能超过 10MB')
  }
  const fd = new FormData()
  fd.append('file', file)
  fd.append('bizType', 'oa_staff_idcard')
  if (staffDlg.form.id) fd.append('bizId', String(staffDlg.form.id))
  const uploaded = await fileApi.upload(fd)
  if (side === 'front') {
    staffDlg.form.idCardFrontFileId = uploaded.id
    staffDlg.form.idCardFrontUrl = uploaded.url
  } else {
    staffDlg.form.idCardBackFileId = uploaded.id
    staffDlg.form.idCardBackUrl = uploaded.url
  }
  await ensureBlob(uploaded.id)
  ElMessage.success(side === 'front' ? '身份证人像面上传成功' : '身份证国徽面上传成功')
}

function clearIdPhoto(side) {
  if (side === 'front') {
    staffDlg.form.idCardFrontFileId = null
    staffDlg.form.idCardFrontUrl = ''
  } else {
    staffDlg.form.idCardBackFileId = null
    staffDlg.form.idCardBackUrl = ''
  }
}

async function saveStaff() {
  if (!staffDlg.form.name?.trim()) return ElMessage.warning('请填写员工姓名')
  if (!staffDlg.form.unitName?.trim()) return ElMessage.warning('请填写单位名称')
  if (!staffDlg.form.position?.trim()) return ElMessage.warning('请填写岗位')
  if (!staffDlg.form.phone?.trim()) return ElMessage.warning('请填写手机号')
  staffDlg.saving = true
  try {
    await parkStaffApi.save(staffDlg.form)
    ElMessage.success('员工信息已保存')
    staffDlg.visible = false
    await loadStaff()
    if (activeTab.value === 'roster') await loadRoster()
  } finally {
    staffDlg.saving = false
  }
}

async function removeStaff(id) {
  await parkStaffApi.remove(id)
  ElMessage.success('已删除员工信息')
  await loadStaff()
}

const idPreview = reactive({ visible: false, title: '', idCardNo: '', frontId: null, backId: null })
async function openIdPreview(row) {
  idPreview.title = `${row.name} - 身份证件预览`
  idPreview.idCardNo = row.idCardNo || ''
  idPreview.frontId = row.idCardFrontFileId || null
  idPreview.backId = row.idCardBackFileId || null
  idPreview.visible = true
  await Promise.all([
    idPreview.frontId ? ensureBlob(idPreview.frontId) : Promise.resolve(),
    idPreview.backId ? ensureBlob(idPreview.backId) : Promise.resolve()
  ])
}
async function previewSingleFile(fileId, label) {
  idPreview.title = label
  idPreview.idCardNo = staffDlg.form.idCardNo || ''
  idPreview.frontId = label.includes('人像') ? fileId : null
  idPreview.backId = label.includes('国徽') ? fileId : null
  idPreview.visible = true
  await ensureBlob(fileId)
}

// ---- 排班表 ----
const shiftPresets = [
  { code: 'MORNING', name: '早班', time: '07:00-15:00', start: '07:00', end: '15:00' },
  { code: 'DAY', name: '白班', time: '08:30-17:30', start: '08:30', end: '17:30' },
  { code: 'EVENING', name: '中班', time: '15:00-23:00', start: '15:00', end: '23:00' },
  { code: 'NIGHT', name: '夜班', time: '23:00-07:00', start: '23:00', end: '07:00' },
  { code: 'REST', name: '休息', time: '', start: '', end: '' },
  { code: 'LEAVE', name: '请假', time: '', start: '', end: '' }
]

function mondayOf(date = new Date()) {
  const d = new Date(date.getFullYear(), date.getMonth(), date.getDate())
  const day = d.getDay() || 7
  d.setDate(d.getDate() - (day - 1))
  return d
}
function fmtDate(d) {
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const dd = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${dd}`
}

const weekStart = ref(mondayOf())
const todayStr = fmtDate(new Date())
const DOW_NAMES = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const weekDays = computed(() => {
  const arr = []
  for (let i = 0; i < 7; i++) {
    const d = new Date(weekStart.value.getTime())
    d.setDate(d.getDate() + i)
    const dateStr = fmtDate(d)
    arr.push({
      dateStr,
      shortDate: dateStr.slice(5),
      dowLabel: DOW_NAMES[i],
      isToday: dateStr === todayStr
    })
  }
  return arr
})

const rosterLoading = ref(false)
const rosterStaff = ref([])
const rosterShifts = ref([])
const rosterFilter = reactive({ unitName: '', keyword: '' })

const shiftMap = computed(() => {
  const m = new Map()
  for (const s of rosterShifts.value) {
    m.set(`${s.staffId}_${s.shiftDate}`, s)
  }
  return m
})
function shiftAt(staffId, dateStr) {
  return shiftMap.value.get(`${staffId}_${dateStr}`)
}
function dutyCountOnDate(dateStr) {
  return rosterShifts.value.filter(s => s.shiftDate === dateStr && s.shiftCode !== 'REST' && s.shiftCode !== 'LEAVE').length
}

async function loadRoster() {
  rosterLoading.value = true
  try {
    const res = await parkStaffApi.roster({
      startDate: weekDays.value[0].dateStr,
      endDate: weekDays.value[6].dateStr,
      unitName: rosterFilter.unitName || undefined,
      keyword: rosterFilter.keyword || undefined
    })
    rosterStaff.value = res?.staffList || []
    rosterShifts.value = res?.shifts || []
  } finally {
    rosterLoading.value = false
  }
}

function shiftWeek(days) {
  const d = new Date(weekStart.value.getTime())
  d.setDate(d.getDate() + days)
  weekStart.value = d
  loadRoster()
}
function resetToThisWeek() {
  weekStart.value = mondayOf()
  loadRoster()
}

const cellDlg = reactive({
  visible: false, saving: false, staffId: null, staffName: '', shiftDate: '',
  shiftCode: 'DAY', shiftName: '白班', startTime: '08:30', endTime: '17:30', postArea: '', remark: ''
})
function openCellShiftDialog(staff, dateStr) {
  const existed = shiftAt(staff.id, dateStr)
  cellDlg.staffId = staff.id
  cellDlg.staffName = staff.name
  cellDlg.shiftDate = dateStr
  cellDlg.shiftCode = existed?.shiftCode || 'DAY'
  cellDlg.shiftName = existed?.shiftName || '白班'
  cellDlg.startTime = existed?.startTime || '08:30'
  cellDlg.endTime = existed?.endTime || '17:30'
  cellDlg.postArea = existed?.postArea || ''
  cellDlg.remark = existed?.remark || ''
  cellDlg.visible = true
}
function pickPreset(target, p) {
  target.shiftCode = p.code
  target.shiftName = p.name
  target.startTime = p.start
  target.endTime = p.end
}
async function saveCellShift() {
  cellDlg.saving = true
  try {
    await parkStaffApi.saveShift({
      staffId: cellDlg.staffId,
      shiftDate: cellDlg.shiftDate,
      shiftCode: cellDlg.shiftCode,
      shiftName: cellDlg.shiftName,
      startTime: cellDlg.startTime,
      endTime: cellDlg.endTime,
      postArea: cellDlg.postArea,
      remark: cellDlg.remark
    })
    ElMessage.success('排班已更新')
    cellDlg.visible = false
    await loadRoster()
  } finally {
    cellDlg.saving = false
  }
}
async function clearCellShift() {
  cellDlg.saving = true
  try {
    await parkStaffApi.saveShift({ staffId: cellDlg.staffId, shiftDate: cellDlg.shiftDate, shiftCode: 'CLEAR' })
    ElMessage.success('已清空当日排班')
    cellDlg.visible = false
    await loadRoster()
  } finally {
    cellDlg.saving = false
  }
}

const batchDlg = reactive({
  visible: false, saving: false, staffIds: [],
  dateRange: [], shiftCode: 'DAY', startTime: '08:30', endTime: '17:30', postArea: ''
})
function openBatchDialog() {
  batchDlg.staffIds = rosterStaff.value.map(s => s.id)
  batchDlg.dateRange = [weekDays.value[0].dateStr, weekDays.value[6].dateStr]
  batchDlg.shiftCode = 'DAY'
  batchDlg.startTime = '08:30'
  batchDlg.endTime = '17:30'
  batchDlg.postArea = ''
  batchDlg.visible = true
}
function onBatchPresetChange(code) {
  const p = shiftPresets.find(x => x.code === code)
  if (p) {
    batchDlg.startTime = p.start
    batchDlg.endTime = p.end
  }
}
async function submitBatchShifts() {
  if (!batchDlg.staffIds.length) return ElMessage.warning('请至少选择一名员工')
  if (!batchDlg.dateRange?.length) return ElMessage.warning('请选择日期范围')
  batchDlg.saving = true
  try {
    const res = await parkStaffApi.batchShifts({
      staffIds: batchDlg.staffIds,
      startDate: batchDlg.dateRange[0],
      endDate: batchDlg.dateRange[1],
      shiftCode: batchDlg.shiftCode,
      startTime: batchDlg.startTime,
      endTime: batchDlg.endTime,
      postArea: batchDlg.postArea
    })
    ElMessage.success(`批量排班完成，共更新 ${res?.count || 0} 条班次`)
    batchDlg.visible = false
    await loadRoster()
  } finally {
    batchDlg.saving = false
  }
}

async function copyPrevWeek() {
  const res = await parkStaffApi.copyPrevWeek({ targetWeekStart: weekDays.value[0].dateStr, overwrite: false })
  ElMessage.success(`已复制上周排班，共补齐 ${res?.count || 0} 条记录`)
  await loadRoster()
}

function exportRosterCsv() {
  const headers = ['姓名', '单位', '岗位', ...weekDays.value.map(d => `${d.dateStr}(${d.dowLabel})`)]
  const rows = rosterStaff.value.map(st => [
    st.name, st.unitName || '', st.position || '',
    ...weekDays.value.map(d => {
      const s = shiftAt(st.id, d.dateStr)
      if (!s) return ''
      return `${s.shiftName}${s.startTime ? ` ${s.startTime}-${s.endTime}` : ''}${s.postArea ? ` [${s.postArea}]` : ''}`
    })
  ])
  const csv = '\uFEFF' + [headers, ...rows].map(r => r.map(v => `"${String(v ?? '').replace(/"/g, '""')}"`).join(',')).join('\n')
  const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `园区排班表_${weekDays.value[0].dateStr}_${weekDays.value[6].dateStr}.csv`
  a.click()
  URL.revokeObjectURL(url)
}

function onTabChange(val) {
  if (val === 'roster') loadRoster()
  else loadStaff()
}

onMounted(() => {
  window.addEventListener('resize', updateMobile)
  loadStaff()
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', updateMobile)
  Object.values(blobUrls).forEach(u => { try { URL.revokeObjectURL(u) } catch {} })
})
</script>

<style scoped>
.staff-page { padding: 16px; }
.top-bar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 14px; }
.top-left { display: flex; flex-wrap: wrap; align-items: center; gap: 14px; }
.mod-title { margin: 0; font-size: 18px; font-weight: 700; color: #1e293b; }
.rule-badge { font-size: 12px; color: #475569; background: #f1f5f9; padding: 5px 10px; border-radius: 999px; }

.kpi-strip { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 10px; margin-bottom: 14px; }
.kpi-card { background: #fff; border: 1px solid #e2e8f0; border-radius: 10px; padding: 12px 14px; display: flex; flex-direction: column; gap: 4px; }
.kpi-card span { font-size: 12px; color: #64748b; }
.kpi-card strong { font-size: 22px; color: #0f172a; }
.kpi-card.ok strong { color: #16a34a; }
.kpi-card.warn strong { color: #d97706; }

.filter-bar { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 10px; margin-bottom: 12px; }
.f-left, .f-right { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.table-card { background: #fff; border: 1px solid #e2e8f0; border-radius: 10px; padding: 12px; }
.muted { font-size: 12px; color: #64748b; }
.id-cell { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.id-photo-badges { display: flex; justify-content: center; gap: 4px; flex-wrap: wrap; }
.empty-box { text-align: center; color: #94a3b8; padding: 36px 12px; font-size: 13px; }

.mobile-staff-list { display: flex; flex-direction: column; gap: 10px; }
.m-staff-card { border: 1px solid #e2e8f0; border-radius: 10px; padding: 12px; background: #fff; }
.ms-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 6px; }
.ms-line { font-size: 13px; color: #334155; margin-bottom: 3px; }
.ms-line span { color: #64748b; }
.ms-actions { display: flex; gap: 8px; margin-top: 8px; }

.id-upload-box { width: 100%; }
.id-dragger :deep(.el-upload-dragger) { padding: 18px 10px; }
.upload-tip { font-size: 12px; color: #64748b; }
.id-thumb-wrap { border: 1px solid #e2e8f0; border-radius: 8px; padding: 6px; text-align: center; background: #f8fafc; }
.id-thumb-wrap img { max-width: 100%; height: 110px; object-fit: contain; cursor: pointer; border-radius: 4px; }
.id-thumb-ops { display: flex; justify-content: center; gap: 12px; margin-top: 4px; }

.preview-meta { margin-bottom: 10px; font-size: 13px; color: #334155; }
.preview-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: 12px; }
.preview-card { border: 1px solid #e2e8f0; border-radius: 8px; padding: 10px; background: #f8fafc; text-align: center; }
.pc-label { font-size: 13px; font-weight: 600; margin-bottom: 8px; color: #1e293b; }
.preview-card img { max-width: 100%; max-height: 360px; object-fit: contain; border-radius: 6px; }

.week-range-pill { font-size: 13px; font-weight: 600; color: #1e293b; background: #eef2ff; padding: 4px 10px; border-radius: 6px; }
.shift-legend { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; margin-bottom: 10px; font-size: 12px; color: #334155; }
.legend-item { display: inline-flex; align-items: center; gap: 5px; }
.shift-dot { width: 10px; height: 10px; border-radius: 50%; display: inline-block; }

.roster-scroll { overflow-x: auto; }
.roster-table { width: 100%; border-collapse: collapse; min-width: 820px; }
.roster-table th, .roster-table td { border: 1px solid #e2e8f0; padding: 8px; text-align: center; vertical-align: middle; }
.roster-table th { background: #f8fafc; font-weight: 600; color: #334155; }
.roster-table th.today, .roster-table td.today { background: #f0f9ff; }
.sticky-col { position: sticky; left: 0; background: #fff; z-index: 2; text-align: left !important; min-width: 160px; }
.roster-table th.sticky-col { background: #f8fafc; z-index: 3; }
.sc-name { font-weight: 600; color: #0f172a; font-size: 13px; }
.sc-unit { font-size: 11px; color: #64748b; margin-top: 2px; }
.shift-cell { cursor: pointer; min-width: 108px; height: 64px; transition: background 0.15s; }
.shift-cell:hover { background: #f1f5f9 !important; }
.cell-add { font-size: 12px; color: #cbd5e1; }
.shift-cell:hover .cell-add { color: #3b82f6; }

.shift-pill { border-radius: 6px; padding: 4px 6px; font-size: 12px; line-height: 1.3; }
.sp-name { font-weight: 600; }
.sp-time { font-size: 11px; opacity: 0.85; }
.sp-area { font-size: 11px; opacity: 0.85; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; max-width: 110px; margin: 0 auto; }

.sc-MORNING { background: #dbeafe; color: #1d4ed8; }
.sc-DAY { background: #dcfce7; color: #15803d; }
.sc-EVENING { background: #ffedd5; color: #c2410c; }
.sc-NIGHT { background: #ede9fe; color: #6d28d9; }
.sc-REST { background: #f1f5f9; color: #64748b; }
.sc-LEAVE { background: #fee2e2; color: #b91c1c; }

.foot-label { font-weight: 600; color: #334155; background: #f8fafc; }
.foot-cell { font-size: 12px; color: #475569; background: #f8fafc; }
.empty-td { padding: 36px !important; color: #94a3b8; }
.preset-btns { display: flex; flex-wrap: wrap; gap: 6px; }
</style>
