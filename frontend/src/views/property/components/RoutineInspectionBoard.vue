<template>
  <div class="page-container routine-page">
    <!-- 顶部主视图切换 -->
    <div class="top-bar">
      <div class="top-left">
        <h3 class="mod-title">{{ moduleMeta.title }}</h3>
        <el-radio-group v-model="activeTab" size="default">
          <el-radio-button value="tasks">{{ isGreening ? '每日养护任务' : '每日巡检任务（24h）' }}</el-radio-button>
          <el-radio-button v-if="isGreening" value="plants">苗木档案库</el-radio-button>
          <el-radio-button v-if="isGreening" value="manual">四季养护手册</el-radio-button>
          <el-radio-button value="analytics">{{ isGreening ? '可视化分析' : '可视化汇总与分析' }}</el-radio-button>
          <el-radio-button value="templates">{{ isGreening ? '养护模板' : '巡检模板' }}</el-radio-button>
        </el-radio-group>
      </div>
    </div>

    <!-- ==================== Tab 1：每日巡检任务（24小时周期，未完成标红） ==================== -->
    <template v-if="activeTab === 'tasks'">
      <div class="filter-bar">
        <div class="f-left">
          <el-button-group size="small">
            <el-button @click="shiftDate(-1)">前一天</el-button>
            <el-button @click="taskDate = todayStr">今天</el-button>
            <el-button @click="shiftDate(1)">后一天</el-button>
          </el-button-group>
          <el-date-picker v-model="taskDate" type="date" size="small" value-format="YYYY-MM-DD" :clearable="false" style="width: 140px" />
          <el-select v-model="filterStatus" placeholder="全部状态" clearable size="small" style="width: 145px">
            <el-option label="全部未完成（标红）" value="INCOMPLETE" />
            <el-option label="待巡检" value="PENDING" />
            <el-option label="巡检中" value="IN_PROGRESS" />
            <el-option label="已逾期未完成" value="OVERDUE" />
            <el-option label="已自动完成" value="COMPLETED" />
          </el-select>
          <el-select v-model="filterInspectorId" :placeholder="`全部${roleLabel}`" clearable size="small" style="width: 145px">
            <el-option v-for="i in inspectors" :key="i.id" :label="`${i.name}（${i.position || roleLabel}）`" :value="i.id" />
          </el-select>
        </div>
        <div class="f-right">
          <el-button size="small" @click="loadTasks">刷新当日任务</el-button>
          <el-button v-if="isGreening" size="small" type="success" plain @click="activeTab = 'plants'">苗木档案库</el-button>
          <el-button size="small" type="primary" plain @click="activeTab = 'templates'">{{ isGreening ? '配置养护模板' : '配置巡检模板' }}</el-button>
        </div>
      </div>

      <!-- 当日速览 KPI -->
      <div class="day-kpi">
        <div class="dk-card"><span>{{ taskDate }} 应检班次</span><strong>{{ taskList.length }}</strong></div>
        <div class="dk-card ok"><span>已自动完成</span><strong>{{ doneCount }}</strong></div>
        <div class="dk-card" :class="{ red: incompleteCount > 0 }"><span>未完成（标红提醒）</span><strong>{{ incompleteCount }}</strong></div>
        <div class="dk-card" :class="{ red: overdueCount > 0 }"><span>已逾期漏检</span><strong>{{ overdueCount }}</strong></div>
        <div class="dk-card" :class="{ warn: totalIssueCount > 0 }"><span>发现异常项</span><strong>{{ totalIssueCount }}</strong></div>
      </div>

      <!-- 巡检任务列表：手机端卡片流 + PC端表格（未完成标红；禁止手动标完成！） -->
      <div class="table-card" v-loading="tasksLoading">
        <div v-if="isMobile" class="mobile-task-list">
          <div
            v-for="row in taskList"
            :key="row.task.id"
            class="m-task-card"
            :class="{ red: row.task.status !== 'COMPLETED', done: row.task.status === 'COMPLETED' }"
          >
            <div class="mt-head">
              <span class="slot-main">{{ row.task.slotLabel }}</span>
              <el-tag v-if="row.task.status === 'COMPLETED'" type="success" effect="dark" size="small">已自动完成</el-tag>
              <el-tag v-else-if="row.task.status === 'OVERDUE'" type="danger" effect="dark" size="small">已逾期未完成</el-tag>
              <el-tag v-else type="danger" effect="plain" size="small">未完成</el-tag>
            </div>
            <div class="t-name">{{ row.task.templateName }}</div>
            <div class="t-area">{{ row.task.area || '-' }} · {{ row.task.inspectorName || `待选${roleLabel}` }}</div>
            <div class="mt-prog">
              <el-progress
                :percentage="progressPct(row.task)"
                :status="row.task.status === 'COMPLETED' ? 'success' : 'exception'"
                :stroke-width="8"
              />
              <div class="prog-txt">
                已拍 {{ row.task.completedItems || 0 }} / {{ row.task.totalItems || 0 }} 项 · 截止 {{ shortTime(row.task.deadlineTime) }}
                <span v-if="row.task.issueCount > 0" class="issue-pill">异常 {{ row.task.issueCount }}</span>
              </div>
            </div>
            <el-button
              style="width: 100%; margin-top: 8px"
              :type="row.task.status === 'COMPLETED' ? 'success' : 'danger'"
              :plain="row.task.status === 'COMPLETED'"
              @click="openTaskDrawer(row)"
            >
              {{ row.task.status === 'COMPLETED' ? '查看水印记录' : '去现场拍照打卡' }}
            </el-button>
          </div>
        </div>

        <el-table v-else :data="taskList" border :row-class-name="taskRowClass">
          <el-table-column label="班次 / 24h窗口" width="165">
            <template #default="{ row }">
              <div class="slot-main">{{ row.task.slotLabel }}</div>
              <div class="slot-sub">截止 {{ shortTime(row.task.deadlineTime) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="巡检任务 / 区域" min-width="220">
            <template #default="{ row }">
              <div class="t-name">{{ row.task.templateName }}</div>
              <div class="t-area">{{ row.task.area || '-' }}</div>
            </template>
          </el-table-column>
          <el-table-column :label="roleLabel" width="175">
            <template #default="{ row }">
              <div v-if="row.task.inspectorName">
                <strong>{{ row.task.inspectorName }}</strong>
                <span class="muted"> {{ row.task.inspectorPosition }}</span>
              </div>
              <span v-else class="muted">待选{{ roleLabel }}（点进去选）</span>
              <div class="muted">{{ row.task.inspectorPhone }}</div>
            </template>
          </el-table-column>
          <el-table-column label="拍照进度（自动判定）" width="190">
            <template #default="{ row }">
              <el-progress
                :percentage="progressPct(row.task)"
                :status="row.task.status === 'COMPLETED' ? 'success' : 'exception'"
                :stroke-width="10"
              />
              <div class="prog-txt">
                已拍 {{ row.task.completedItems || 0 }} / {{ row.task.totalItems || 0 }} 项
                <span v-if="row.task.issueCount > 0" class="issue-pill">异常 {{ row.task.issueCount }}</span>
                <span v-if="row.carryoverIssueCount > 0" class="carryover-pill">遗留未闭环 {{ row.carryoverIssueCount }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="128" align="center">
            <template #default="{ row }">
              <el-tag v-if="row.task.status === 'COMPLETED'" type="success" effect="dark">已自动完成</el-tag>
              <el-tag v-else-if="row.task.status === 'OVERDUE'" type="danger" effect="dark">已逾期未完成</el-tag>
              <el-tag v-else-if="row.task.status === 'IN_PROGRESS'" type="danger" effect="plain">巡检中（未完）</el-tag>
              <el-tag v-else type="danger" effect="plain">待巡检（未完）</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="自动完成时间" width="155">
            <template #default="{ row }">{{ row.task.completedTime || '-' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="145" fixed="right" align="center">
            <template #default="{ row }">
              <el-button
                :type="row.task.status === 'COMPLETED' ? 'success' : 'danger'"
                :plain="row.task.status === 'COMPLETED'"
                size="small"
                @click="openTaskDrawer(row)"
              >
                {{ row.task.status === 'COMPLETED' ? '查看水印记录' : '去拍照打卡' }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="!tasksLoading && !taskList.length" class="empty-box">
          {{ taskDate }} 暂无排班任务；请到「{{ isGreening ? '养护模板' : '巡检模板' }}」启用或新增模板。
        </div>
      </div>
    </template>

    <!-- ==================== Tab：苗木档案库（仅绿化养护） ==================== -->
    <GreeningPlantArchivePanel
      v-else-if="isGreening && activeTab === 'plants'"
      @template-generated="onPlantTemplateGenerated"
      @plants-changed="onGreeningPlantsChanged"
    />

    <!-- ==================== Tab：四季养护手册（仅绿化养护） ==================== -->
    <GreeningManualPanel v-else-if="isGreening && activeTab === 'manual'" />

    <!-- ==================== Tab 2：可视化汇总与分析 ==================== -->
    <RoutineAnalyticsPanel v-else-if="activeTab === 'analytics'" ref="analyticsRef" :module-type="moduleType" />

    <!-- ==================== Tab：巡检模板 / 养护模板（内含模板配置、巡检人/养护人管理、报告管理） ==================== -->
    <template v-else-if="activeTab === 'templates'">
      <div class="tpl-sub-bar">
        <el-radio-group v-model="templateSubTab" size="small">
          <el-radio-button value="list">{{ isGreening ? '养护模板配置' : '巡检模板配置' }}</el-radio-button>
          <el-radio-button value="inspectors">{{ roleLabel }}管理</el-radio-button>
          <el-radio-button value="reports">{{ isGreening ? '养护报告管理' : '巡检报告管理' }}</el-radio-button>
        </el-radio-group>
      </div>

      <div v-if="templateSubTab === 'list'" class="table-card" v-loading="templatesLoading">
        <div class="toolbar">
          <el-button type="primary" @click="openTemplateDialog(null)"><el-icon><Plus /></el-icon>{{ isGreening ? '新增养护模板' : '新增巡检模板' }}</el-button>
          <el-button v-if="isGreening" type="success" plain @click="activeTab = 'plants'">从苗木档案一键生成</el-button>
        </div>
        <el-table :data="templateList" border stripe>
          <el-table-column label="模板名称 / 默认区域" min-width="220">
            <template #default="{ row }">
              <div class="t-name">{{ row.template.name }}</div>
              <div class="t-area">{{ row.template.area || '-' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="频率" min-width="210">
            <template #default="{ row }">
              <el-tag size="small" :type="row.template.freqType === 'MONTHLY' ? 'warning' : 'primary'" effect="plain">{{ freqSummary(row.template) }}</el-tag>
              <div class="muted" style="margin-top: 3px">
                {{ row.template.freqType === 'MONTHLY' ? '每月一次（遇小月自动按月末日）' : weekdaysText(row.template.weekdays) }}
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="isGreening ? '预设养护项' : '预设检查项'" width="100" align="center">
            <template #default="{ row }">{{ (row.items || []).length }} 项</template>
          </el-table-column>
          <el-table-column label="状态" width="85" align="center">
            <template #default="{ row }">
              <el-tag :type="row.template.status === 1 ? 'success' : 'info'" size="small">
                {{ row.template.status === 1 ? '启用' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="145" fixed="right" align="center">
            <template #default="{ row }">
              <el-button link type="primary" @click="openTemplateDialog(row)">编辑模板</el-button>
              <el-popconfirm title="确认删除该模板？（将同步删除当天的关联任务）" @confirm="removeTemplate(row.template.id)">
                <template #reference><el-button link type="danger">删除</el-button></template>
              </el-popconfirm>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <!-- 子Tab：巡检人 / 养护人管理 -->
      <div v-else-if="templateSubTab === 'inspectors'" class="table-card" v-loading="inspectorsLoading">
        <div class="toolbar">
          <el-button type="primary" @click="openInspectorDialog(null)"><el-icon><Plus /></el-icon>新建{{ roleLabel }}</el-button>
        </div>
        <el-table :data="allInspectors" border stripe>
          <el-table-column prop="name" label="姓名" width="130" />
          <el-table-column prop="phone" label="联系电话" width="145" />
          <el-table-column prop="position" label="职位 / 岗位" width="150" />
          <el-table-column label="负责条线" min-width="200">
            <template #default="{ row }">{{ scopeLabel(row.moduleScope) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="85" align="center">
            <template #default="{ row }">
              <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? '在岗' : '停用' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="remark" label="备注" min-width="150" show-overflow-tooltip />
          <el-table-column label="操作" width="130" fixed="right" align="center">
            <template #default="{ row }">
              <el-button link type="primary" @click="openInspectorDialog(row)">编辑</el-button>
              <el-popconfirm title="确认删除该人员？" @confirm="removeInspector(row.id)">
                <template #reference><el-button link type="danger">删除</el-button></template>
              </el-popconfirm>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <!-- 子Tab：巡检报告 / 养护报告管理 -->
      <RoutineReportPanel
        v-else
        :module-type="moduleType"
        :module-title="moduleMeta.title"
      />
    </template>

    <!-- ==================== 任务执行抽屉（逐项即时拍照打卡） ==================== -->
    <el-drawer
      v-model="drawerVisible"
      :title="drawerTitle"
      :size="isMobile ? '100%' : '780px'"
      append-to-body
      destroy-on-close
      class="inspection-task-drawer"
    >
      <template #header>
        <div class="drawer-nav-bar">
          <el-button class="drawer-back-btn" type="primary" plain size="small" @click="drawerVisible = false">
            <el-icon><ArrowLeft /></el-icon>返回
          </el-button>
          <span class="drawer-nav-title">{{ drawerTitle }}</span>
        </div>
      </template>
      <template v-if="currentTask">
        <div class="drawer-head-card" :class="{ done: currentTask.task.status === 'COMPLETED', red: currentTask.task.status !== 'COMPLETED' }">
          <div>
            <div class="dh-title">{{ currentTask.task.templateName }} · {{ currentTask.task.slotLabel }}</div>
            <div class="dh-meta">
              巡检人：<strong>{{ resolvedInspectorName || '待选择（请在下方选定）' }}</strong>
              <span v-if="currentTask.task.inspectorPosition || currentTask.task.inspectorPhone">
                （{{ currentTask.task.inspectorPosition || '-' }} / {{ currentTask.task.inspectorPhone || '-' }}）
              </span>
              · 区域：{{ currentTask.task.area || '-' }}
            </div>
            <div class="dh-meta">截止时间：{{ currentTask.task.deadlineTime }} · 进度：{{ currentTask.task.completedItems }} / {{ currentTask.task.totalItems }} 项</div>
          </div>
          <el-tag :type="currentTask.task.status === 'COMPLETED' ? 'success' : 'danger'" effect="dark" size="large">
            {{ currentTask.task.status === 'COMPLETED' ? '已自动完成' : (currentTask.task.status === 'OVERDUE' ? '已逾期未完成' : '未完成（需全项拍照）') }}
          </el-tag>
        </div>

        <div class="shift-inspector-bar" :class="{ missing: !hasSavedInspector }">
          <span class="sib-label"><span class="req-star">*</span>本班次{{ roleLabel }}（必选，可多选）：</span>
          <el-select
            v-model="selectedTaskInspectorIds"
            multiple
            filterable
            collapse-tags
            collapse-tags-tooltip
            :placeholder="`请先选择本班次${roleLabel}（必选）`"
            size="small"
            style="flex: 1; min-width: 200px"
            :loading="assigningInspectors"
            @change="onTaskInspectorsChange"
          >
            <el-option v-for="i in inspectors" :key="i.id" :label="`${i.name}（${i.position || roleLabel} · ${i.phone || '无电话'}）`" :value="i.id" />
          </el-select>
          <el-button size="small" type="primary" plain @click="openInspectorDialog(null, true)">+ 新建{{ roleLabel }}</el-button>
        </div>

        <el-alert
          v-if="!hasSavedInspector"
          type="warning"
          show-icon
          :closable="false"
          style="margin-bottom: 10px"
          :title="assigningInspectors ? `正在保存本班次${roleLabel}，请稍候...` : `必须先在上方选定本班次${roleLabel}，保存后才可解锁下方现场拍照打卡。`"
        />

        <el-alert
          v-if="currentTask.task.status !== 'COMPLETED'"
          type="error"
          show-icon
          :closable="false"
          style="margin-bottom: 12px"
          title="系统已禁用手动勾完成：请逐项完成现场即时拍照上传，全部预设检查项拍完后本任务自动变为「已完成」。"
        />

        <div class="check-item-list">
          <div
            v-for="item in currentTask.items"
            :key="item.id"
            class="ci-card"
            :class="{ checked: item.checked === 1, abnormal: item.checked === 1 && item.result === 'ABNORMAL', unchecked: item.checked !== 1 }"
          >
            <div class="ci-top">
              <div class="ci-title">
                <span class="seq-badge">{{ item.seqNo }}</span>
                <strong>{{ item.itemName }}</strong>
                <el-tag size="small" effect="plain">{{ item.areaPoint || currentTask.task.area }}</el-tag>
                <el-tag v-if="isGreening && item.plantName" size="small" type="success" effect="light">🌳 {{ item.plantName }}</el-tag>
                <el-tag v-if="isGreening && item.careType" size="small" type="primary" effect="plain">{{ item.careType }}</el-tag>
              </div>
              <div class="ci-status">
                <el-tag v-if="item.checked !== 1" type="danger" size="small" effect="dark">未拍照（标红）</el-tag>
                <el-tag v-else-if="item.result === 'ABNORMAL'" type="danger" size="small" effect="plain">已拍照 · 发现异常</el-tag>
                <el-tag v-else type="success" size="small" effect="plain">已拍照 · 正常</el-tag>
                <el-tag v-if="item.workOrderId || item.workOrderCode" type="warning" size="small" effect="dark" style="margin-left: 6px">
                  已上报{{ item.workOrderStatusLabel ? ` · ${item.workOrderStatusLabel}` : '' }}
                </el-tag>
              </div>
            </div>
            <div v-if="item.standard" class="ci-std">{{ isGreening ? '养护标准' : '检查标准' }}：{{ item.standard }}</div>

            <!-- 绿化养护关联苗木现场速查卡片 -->
            <div v-if="isGreening && item.plantId && greeningPlantsById[item.plantId]" class="plant-guide-wrap">
              <el-button link type="success" size="small" @click="togglePlantGuide(item.id)">
                {{ expandedPlantItems[item.id] ? '收起苗木养护标准' : '展开苗木档案与养护标准' }}
              </el-button>
              <div v-if="expandedPlantItems[item.id]" class="plant-guide-card">
                <div class="pg-tags">
                  <el-tag size="small" type="success" effect="plain">{{ greeningPlantsById[item.plantId].category }}</el-tag>
                  <el-tag size="small" effect="plain">{{ greeningPlantsById[item.plantId].lightHabit || '喜阳' }}</el-tag>
                  <el-tag size="small" type="info" effect="plain">{{ greeningPlantsById[item.plantId].waterHabit || '适中' }}</el-tag>
                </div>
                <div v-if="greeningPlantsById[item.plantId].identifyFeature"><strong>识别特征：</strong>{{ greeningPlantsById[item.plantId].identifyFeature }}</div>
                <div v-if="greeningPlantsById[item.plantId].wateringStd"><strong>浇水：</strong>{{ greeningPlantsById[item.plantId].wateringStd }}</div>
                <div v-if="greeningPlantsById[item.plantId].pruningStd"><strong>修剪：</strong>{{ greeningPlantsById[item.plantId].pruningStd }}</div>
                <div v-if="greeningPlantsById[item.plantId].fertilizingStd"><strong>施肥：</strong>{{ greeningPlantsById[item.plantId].fertilizingStd }}</div>
                <div v-if="greeningPlantsById[item.plantId].pestControlStd"><strong>病虫害：</strong>{{ greeningPlantsById[item.plantId].pestControlStd }}</div>
                <div v-if="greeningPlantsById[item.plantId].careTips" class="pg-tip"><strong>注意：</strong>{{ greeningPlantsById[item.plantId].careTips }}</div>
              </div>
            </div>

            <!-- 同位置前期班次已上报且工单尚未处理完成的遗留异常（处理完成后自动消失） -->
            <div v-if="item.carryoverIssues && item.carryoverIssues.length" class="carryover-box">
              <div class="carryover-head">⚠️ 同位置遗留未闭环异常（已上报 · 工单处理完成后自动消失）</div>
              <div v-for="(ci, cidx) in item.carryoverIssues" :key="cidx" class="carryover-row">
                <div class="carryover-main">
                  <el-tag size="small" type="warning" effect="dark">已上报 · {{ ci.workOrderStatusLabel || '处理中' }}</el-tag>
                  <strong class="carryover-cat">[{{ ci.issueCategory }}]</strong>
                  <span>{{ ci.issueDesc || '详见关联工单' }}</span>
                  <span class="carryover-meta">（{{ ci.taskDate || '' }} {{ ci.slotLabel || '' }} 上报 · 工单 {{ ci.workOrderCode }}）</span>
                </div>
                <el-button link type="primary" size="small" @click="viewWorkOrder({ workOrderId: ci.workOrderId })">查看工单</el-button>
              </div>
            </div>

            <!-- 已上传水印照片缩略图 -->
            <div v-if="parsePhotos(item).length" class="photo-row">
              <div v-for="(p, pi) in parsePhotos(item)" :key="pi" class="photo-thumb" @click="previewPhoto(p.fileId)">
                <img v-if="photoBlobUrls[p.fileId]" :src="photoBlobUrls[p.fileId]" alt="水印照片" />
                <span v-else class="loading-img">加载中...</span>
              </div>
              <div class="photo-meta">
                <div>打卡人：{{ item.capturedBy || '-' }}</div>
                <div>时间：{{ item.capturedTime || '-' }}</div>
                <div v-if="item.result === 'ABNORMAL'" class="abn-txt">
                  [{{ item.issueCategory }}] {{ item.issueDesc }}
                </div>
              </div>
            </div>

            <div class="ci-actions">
              <el-button
                :type="item.checked === 1 ? 'primary' : 'danger'"
                :plain="item.checked === 1"
                size="small"
                :disabled="!hasSavedInspector"
                @click="openCaptureDialog(item)"
              >
                <el-icon><Camera /></el-icon>
                {{ !hasSavedInspector ? `请先选${roleLabel}` : (item.checked === 1 ? '补拍 / 重拍水印照' : '立即现场拍照打卡') }}
              </el-button>
              <template v-if="item.checked === 1 && item.result === 'ABNORMAL'">
                <el-button
                  v-if="item.workOrderCode || item.workOrderId"
                  type="success"
                  size="small"
                  plain
                  @click="viewWorkOrder(item)"
                >
                  已上报 · 工单 {{ item.workOrderCode || `#${item.workOrderId}` }}（查看工单）
                </el-button>
                <el-button v-else type="warning" size="small" plain @click="convertItemToOrder(item)">
                  转物业报修工单（完善信息）
                </el-button>
              </template>
            </div>
          </div>
        </div>
      </template>
      <template v-if="isMobile" #footer>
        <div class="drawer-mobile-footer">
          <el-button type="primary" plain style="width: 100%" @click="drawerVisible = false">
            <el-icon><ArrowLeft /></el-icon>返回巡检任务列表
          </el-button>
        </div>
      </template>
    </el-drawer>

    <!-- ==================== 现场即时拍照 + 自动水印弹窗 ==================== -->
    <el-dialog v-model="captureDlg.visible" title="现场即时拍照打卡" :width="isMobile ? '94vw' : '680px'" top="5vh" destroy-on-close append-to-body>
      <template v-if="captureDlg.item && currentTask">
        <div class="cap-info">
          <div><strong>{{ isGreening ? '养护项' : '检查项' }}：</strong>{{ captureDlg.item.itemName }}</div>
          <div><strong>{{ isGreening ? '养护区域' : '检查区域' }}：</strong>{{ captureDlg.item.areaPoint || currentTask.task.area }}</div>
          <div v-if="captureDlg.item.standard"><strong>{{ isGreening ? '养护标准' : '检查标准' }}：</strong>{{ captureDlg.item.standard }}</div>
          <template v-if="isGreening && captureDlg.item.plantId && greeningPlantsById[captureDlg.item.plantId]">
            <div class="cap-plant-tip">
              <strong>苗木提示（{{ greeningPlantsById[captureDlg.item.plantId].name }}）：</strong>
              {{ greeningPlantsById[captureDlg.item.plantId].lightHabit }} / {{ greeningPlantsById[captureDlg.item.plantId].waterHabit }}
              <span v-if="greeningPlantsById[captureDlg.item.plantId].careTips"> · {{ greeningPlantsById[captureDlg.item.plantId].careTips }}</span>
            </div>
          </template>
        </div>

        <el-form :model="captureDlg" label-width="82px" size="small" style="margin-bottom: 10px">
          <el-row :gutter="10">
            <el-col :xs="24" :sm="12">
              <el-form-item label="检查结论">
                <el-radio-group v-model="captureDlg.result">
                  <el-radio value="NORMAL">正常</el-radio>
                  <el-radio value="ABNORMAL">发现异常</el-radio>
                </el-radio-group>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12">
              <el-form-item label="现场巡检人">
                <el-input v-model="captureDlg.capturedBy" placeholder="自动带入模板巡检人" />
              </el-form-item>
            </el-col>
            <template v-if="captureDlg.result === 'ABNORMAL'">
              <el-col :xs="24" :sm="10">
                <el-form-item label="异常分类" required>
                  <el-select v-model="captureDlg.issueCategory" style="width: 100%">
                    <el-option v-for="c in issueCategories" :key="c" :label="c" :value="c" />
                  </el-select>
                </el-form-item>
              </el-col>
              <el-col :xs="24" :sm="14">
                <el-form-item label="问题描述" required>
                  <el-input v-model="captureDlg.issueDesc" placeholder="请简述现场发现的问题" />
                </el-form-item>
              </el-col>
            </template>
          </el-row>
        </el-form>

        <LiveWatermarkCamera
          :inspector-name="captureDlg.capturedBy || currentTask.task.inspectorName"
          :inspector-position="currentTask.task.inspectorPosition"
          :inspector-phone="currentTask.task.inspectorPhone"
          :area="captureDlg.item.areaPoint || currentTask.task.area"
          :task-title="`${moduleMeta.title} · ${currentTask.task.templateName}`"
          :item-name="captureDlg.item.itemName"
          :result-label="captureDlg.result === 'ABNORMAL' ? '发现异常' : '正常'"
          @uploaded="onPhotoUploaded"
        />

        <div v-if="captureDlg.photos.length" class="cap-uploaded-list">
          <div class="sub">本次已拍水印照片（{{ captureDlg.photos.length }} / 最少 {{ captureDlg.item.minPhotos || 1 }} 张）：</div>
          <div class="photo-row">
            <div v-for="(p, idx) in captureDlg.photos" :key="p.fileId" class="photo-thumb">
              <img v-if="photoBlobUrls[p.fileId]" :src="photoBlobUrls[p.fileId]" alt="已拍" @click="previewPhoto(p.fileId)" />
              <el-button class="del-p" circle size="small" type="danger" @click="captureDlg.photos.splice(idx, 1)">×</el-button>
            </div>
          </div>
        </div>
      </template>
      <template #footer>
        <el-button @click="captureDlg.visible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="captureDlg.submitting"
          :disabled="!captureDlg.photos.length"
          @click="submitCapture"
        >
          提交打卡（{{ captureDlg.photos.length }} 张水印照）
        </el-button>
      </template>
    </el-dialog>

    <!-- ==================== 巡检模板新增/编辑弹窗 ==================== -->
    <el-dialog v-model="tplDlg.visible" :title="tplDlg.form.id ? '编辑巡检模板' : '新增巡检模板'" :width="isMobile ? '96vw' : '880px'" top="4vh" destroy-on-close>
      <el-form :model="tplDlg.form" label-width="110px" size="small">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="模板名称" required>
              <el-input v-model="tplDlg.form.name" placeholder="如：配电房与消防水泵每日巡检" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="默认巡检区域">
              <el-input v-model="tplDlg.form.area" placeholder="如：配电房 / 1-8层公共区" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="状态">
              <el-radio-group v-model="tplDlg.form.status">
                <el-radio :value="1">启用</el-radio>
                <el-radio :value="0">停用</el-radio>
              </el-radio-group>
              <span class="muted" style="margin-left: 14px">巡检人无需在模板指定，点进每日巡检班次时可现场多选。</span>
            </el-form-item>
          </el-col>

          <!-- 巡检频率配置 -->
          <el-col :span="24">
            <el-form-item label="巡检频率模式">
              <el-radio-group v-model="tplDlg.form.freqType">
                <el-radio value="DAILY_SLOTS">每日固定时段（如 09:00, 15:00, 21:00）</el-radio>
                <el-radio value="INTERVAL_HOURS">24小时内每隔 N 小时巡检一次</el-radio>
                <el-radio value="MONTHLY">每月一次（按每月固定日期）</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>

          <template v-if="tplDlg.form.freqType === 'DAILY_SLOTS'">
            <el-col :span="24">
              <el-form-item label="每日打卡时段">
                <el-input v-model="tplDlg.form.timeSlots" placeholder="英文逗号分隔，例如 09:00,15:00,21:00（每个时段自动生成一次任务）" />
              </el-form-item>
            </el-col>
          </template>
          <template v-else-if="tplDlg.form.freqType === 'MONTHLY'">
            <el-col :xs="24" :sm="12">
              <el-form-item label="每月执行日期" required>
                <el-select v-model="tplDlg.form.monthDay" style="width: 100%">
                  <el-option v-for="d in 31" :key="d" :label="d === 31 ? '每月 31 日（小月自动按月末）' : `每月 ${d} 日`" :value="d" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12">
              <el-form-item label="开始时间">
                <el-input v-model="tplDlg.form.startTime" placeholder="09:00（当日 23:59 截止）" />
              </el-form-item>
            </el-col>
          </template>
          <template v-else>
            <el-col :span="8">
              <el-form-item label="每隔几小时">
                <el-select v-model="tplDlg.form.intervalHours" style="width: 100%">
                  <el-option v-for="h in [1, 2, 3, 4, 6, 8, 12, 24]" :key="h" :label="`每 ${h} 小时一次`" :value="h" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="开始时间">
                <el-input v-model="tplDlg.form.startTime" placeholder="00:00" />
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="截止时间">
                <el-input v-model="tplDlg.form.endTime" placeholder="24:00" />
              </el-form-item>
            </el-col>
          </template>

          <el-col v-if="tplDlg.form.freqType !== 'MONTHLY'" :span="24">
            <el-form-item label="执行星期">
              <el-checkbox-group v-model="tplDlg.weekdayArr">
                <el-checkbox v-for="w in weekdayOptions" :key="w.val" :value="w.val">{{ w.label }}</el-checkbox>
              </el-checkbox-group>
            </el-form-item>
          </el-col>
        </el-row>

        <div class="items-editor-head">
          <strong>{{ isGreening ? '预设养护项清单（可关联苗木档案自动带出养护标准）' : '预设检查项清单（全部项现场即时拍照完成后自动结束该次巡检）' }}</strong>
          <el-button size="small" type="primary" plain @click="addTplItem">+ 添加{{ isGreening ? '养护项' : '检查项' }}</el-button>
        </div>
        <el-table :data="tplDlg.items" border size="small" max-height="280">
          <el-table-column type="index" label="#" width="44" align="center" />
          <el-table-column v-if="isGreening" label="关联苗木（可选）" width="165">
            <template #default="{ row }">
              <el-select
                v-model="row.plantId"
                clearable
                filterable
                size="small"
                placeholder="选择苗木"
                style="width: 100%"
                @change="(pid) => onTplItemPlantChange(row, pid)"
              >
                <el-option v-for="p in greeningPlants" :key="p.id" :label="`${p.name}（${p.zoneName || p.category}）`" :value="p.id" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column v-if="isGreening" label="养护类型" width="115">
            <template #default="{ row }">
              <el-select
                v-model="row.careType"
                clearable
                size="small"
                placeholder="类型"
                style="width: 100%"
                @change="() => onTplItemCareTypeChange(row)"
              >
                <el-option v-for="ct in GREENING_CARE_TYPES" :key="ct" :label="ct" :value="ct" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column :label="isGreening ? '养护项内容' : '检查项内容'" min-width="180">
            <template #default="{ row }"><el-input v-model="row.itemName" size="small" :placeholder="isGreening ? '如：大叶榕浇水与巡查' : '如：配电柜电压及温升检查'" /></template>
          </el-table-column>
          <el-table-column label="具体区域/点位" width="145">
            <template #default="{ row }"><el-input v-model="row.areaPoint" size="small" placeholder="留空沿用默认区域" /></template>
          </el-table-column>
          <el-table-column :label="isGreening ? '养护合格标准' : '检查合格标准'" min-width="190">
            <template #default="{ row }"><el-input v-model="row.standard" size="small" placeholder="合格判定标准" /></template>
          </el-table-column>
          <el-table-column label="最少拍照" width="80" align="center">
            <template #default="{ row }"><el-input-number v-model="row.minPhotos" :min="1" :max="5" :controls="false" size="small" style="width: 52px" /></template>
          </el-table-column>
          <el-table-column label="删" width="48" align="center">
            <template #default="{ $index }">
              <el-button link type="danger" size="small" @click="tplDlg.items.splice($index, 1)">删</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-form>
      <template #footer>
        <el-button @click="tplDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="tplDlg.saving" @click="saveTemplate">保存模板并同步今日任务</el-button>
      </template>
    </el-dialog>

    <!-- ==================== 新建/编辑巡检人弹窗 ==================== -->
    <el-dialog v-model="insDlg.visible" :title="insDlg.form.id ? '编辑巡检人' : '新建巡检人'" :width="isMobile ? '92vw' : '480px'" append-to-body destroy-on-close>
      <el-form :model="insDlg.form" label-width="88px" size="small">
        <el-form-item label="姓名" required><el-input v-model="insDlg.form.name" placeholder="请输入姓名" /></el-form-item>
        <el-form-item label="联系电话" required><el-input v-model="insDlg.form.phone" placeholder="请输入手机号码" /></el-form-item>
        <el-form-item label="职位/岗位" required><el-input v-model="insDlg.form.position" placeholder="如：工程巡检员 / 保安队长 / 保洁主管" /></el-form-item>
        <el-form-item label="负责条线">
          <el-checkbox-group v-model="insDlg.scopes">
            <el-checkbox value="EQUIPMENT">设备巡检</el-checkbox>
            <el-checkbox value="PATROL">安防巡更</el-checkbox>
            <el-checkbox value="CLEANING">保洁检查</el-checkbox>
            <el-checkbox value="GREENING">绿化养护</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="insDlg.form.status">
            <el-radio :value="1">在岗</el-radio>
            <el-radio :value="0">停用</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="备注"><el-input v-model="insDlg.form.remark" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="insDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="insDlg.saving" @click="saveInspector">保存</el-button>
      </template>
    </el-dialog>

    <!-- 水印照片高清大图预览 -->
    <el-dialog v-model="previewDlg.visible" title="现场水印照片查验" :width="isMobile ? '95vw' : '860px'" append-to-body>
      <div class="big-preview">
        <img v-if="previewDlg.url" :src="previewDlg.url" alt="现场水印照片" />
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowLeft, Camera, Plus } from '@element-plus/icons-vue'
import { routineInspectionApi, greeningPlantApi } from '@/api/property'
import { fileApi } from '@/api/file'
import { useResponsive } from '@/composables/useResponsive'
import LiveWatermarkCamera from './LiveWatermarkCamera.vue'
import RoutineAnalyticsPanel from './RoutineAnalyticsPanel.vue'
import RoutineReportPanel from './RoutineReportPanel.vue'
import GreeningPlantArchivePanel from './GreeningPlantArchivePanel.vue'
import GreeningManualPanel from './GreeningManualPanel.vue'

const router = useRouter()
const { isMobile } = useResponsive()

const props = defineProps({
  /** EQUIPMENT | PATROL | CLEANING | GREENING */
  moduleType: { type: String, required: true }
})

const MODULE_META = {
  EQUIPMENT: { title: '设备巡检', categories: ['设备故障', '仪表异常', '异响温升', '渗漏风险', '安全隐患', '其他异常'] },
  PATROL: { title: '安防巡更', categories: ['消防通道占用', '门禁/道闸异常', '监控/照明故障', '周界安全隐患', '人员/车辆违规', '其他异常'] },
  CLEANING: { title: '保洁检查', categories: ['地面脏污/积水', '卫生间异味/缺耗材', '垃圾满溢未清', '墙面/设施积灰', '消杀不到位', '其他异常'] },
  GREENING: { title: '绿化养护', categories: ['黄叶枯枝', '病虫害', '缺水干旱', '积水烂根', '倒伏倾斜', '杂草丛生', '修剪需求', '滴灌故障', '其他异常'] }
}
const GREENING_CARE_TYPES = ['浇水', '修剪', '施肥', '病虫害防治', '除草保洁', '综合养护']
const moduleMeta = computed(() => MODULE_META[props.moduleType] || MODULE_META.EQUIPMENT)
const isGreening = computed(() => props.moduleType === 'GREENING')
const roleLabel = computed(() => (isGreening.value ? '养护人' : '巡检人'))
const issueCategories = computed(() => moduleMeta.value.categories)

const greeningPlants = ref([])
const greeningPlantsById = computed(() => {
  const m = {}
  for (const p of greeningPlants.value) {
    if (p?.id) m[p.id] = p
  }
  return m
})
const expandedPlantItems = reactive({})

function togglePlantGuide(itemId) {
  expandedPlantItems[itemId] = !expandedPlantItems[itemId]
}

async function loadGreeningPlants() {
  if (!isGreening.value) return
  try {
    const res = await greeningPlantApi.list({})
    greeningPlants.value = res?.records || []
  } catch { /* ignore */ }
}

function onGreeningPlantsChanged(list) {
  if (Array.isArray(list)) greeningPlants.value = list
}

async function onPlantTemplateGenerated() {
  await Promise.all([loadTemplates(), loadTasks()])
  activeTab.value = 'tasks'
}

function buildPlantCareStandard(plant, careType) {
  if (!plant) return ''
  if (careType === '浇水') return plant.wateringStd || plant.careTips || ''
  if (careType === '修剪') return plant.pruningStd || plant.careTips || ''
  if (careType === '施肥') return plant.fertilizingStd || plant.careTips || ''
  if (careType === '病虫害防治') return plant.pestControlStd || plant.careTips || ''
  const parts = []
  if (plant.wateringStd) parts.push(`浇水：${plant.wateringStd}`)
  if (plant.pruningStd) parts.push(`修剪：${plant.pruningStd}`)
  if (plant.pestControlStd) parts.push(`防治：${plant.pestControlStd}`)
  return parts.join('；').slice(0, 220)
}

function onTplItemPlantChange(row, plantId) {
  const p = plantId ? greeningPlantsById.value[plantId] : null
  if (!p) {
    row.plantName = ''
    return
  }
  row.plantName = p.name
  if (!row.careType) row.careType = '综合养护'
  if (!row.areaPoint) row.areaPoint = p.zoneName || ''
  row.itemName = `${p.name} · ${row.careType}`
  row.standard = buildPlantCareStandard(p, row.careType)
}

function onTplItemCareTypeChange(row) {
  const p = row.plantId ? greeningPlantsById.value[row.plantId] : null
  if (!p) return
  const ct = row.careType || '综合养护'
  row.itemName = `${p.name} · ${ct}`
  row.standard = buildPlantCareStandard(p, ct)
}

const weekdayOptions = [
  { val: '1', label: '周一' }, { val: '2', label: '周二' }, { val: '3', label: '周三' },
  { val: '4', label: '周四' }, { val: '5', label: '周五' }, { val: '6', label: '周六' }, { val: '7', label: '周日' }
]

const _now = new Date()
const todayStr = `${_now.getFullYear()}-${String(_now.getMonth() + 1).padStart(2, '0')}-${String(_now.getDate()).padStart(2, '0')}`
const activeTab = ref('tasks')
const templateSubTab = ref('list')
const taskDate = ref(todayStr)
const filterStatus = ref('')
const filterInspectorId = ref(null)

const tasksLoading = ref(false)
const templatesLoading = ref(false)
const inspectorsLoading = ref(false)
const taskList = ref([])
const templateList = ref([])
const inspectors = ref([])
const allInspectors = ref([])
const analyticsRef = ref(null)

const doneCount = computed(() => taskList.value.filter((x) => x.task.status === 'COMPLETED').length)
const overdueCount = computed(() => taskList.value.filter((x) => x.task.status === 'OVERDUE').length)
const incompleteCount = computed(() => taskList.value.filter((x) => x.task.status !== 'COMPLETED').length)
const totalIssueCount = computed(() => taskList.value.reduce((s, x) => s + Number(x.task.issueCount || 0), 0))

function shiftDate(days) {
  const d = new Date(`${taskDate.value}T00:00:00`)
  d.setDate(d.getDate() + days)
  const pad = (n) => String(n).padStart(2, '0')
  taskDate.value = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

function progressPct(t) {
  if (!t?.totalItems) return 0
  return Math.min(100, Math.round(((t.completedItems || 0) / t.totalItems) * 100))
}

function shortTime(dt) {
  if (!dt) return '-'
  return String(dt).slice(5, 16)
}

function taskRowClass({ row }) {
  return row.task.status !== 'COMPLETED' ? 'row-incomplete' : ''
}

function freqSummary(tpl) {
  if (tpl.freqType === 'MONTHLY') {
    return `每月 ${tpl.monthDay || 1} 日（${tpl.startTime || '09:00'} 开始）`
  }
  if (tpl.freqType === 'INTERVAL_HOURS') {
    return `每 ${tpl.intervalHours || 4} 小时（${tpl.startTime || '00:00'}~${tpl.endTime || '24:00'}）`
  }
  return `固定时段：${tpl.timeSlots || '09:00'}`
}

function weekdaysText(w) {
  if (!w || w === '1,2,3,4,5,6,7') return '每天执行'
  if (w === '1,2,3,4,5') return '周一至周五'
  const map = { 1: '一', 2: '二', 3: '三', 4: '四', 5: '五', 6: '六', 7: '日' }
  return '每周' + w.split(',').map((k) => map[k.trim()] || k).join('、')
}

function scopeLabel(scope) {
  if (!scope || scope === 'ALL') return '全部四条线'
  const map = { EQUIPMENT: '设备巡检', PATROL: '安防巡更', CLEANING: '保洁检查', GREENING: '绿化养护' }
  return scope.split(',').map((s) => map[s.trim()] || s).join(' / ')
}

// ---- 鉴权照片 Blob 缓存（/api/file/download/{id} 需携带 JWT） ----
const photoBlobUrls = reactive({})
async function ensurePhotoBlob(fileId) {
  if (!fileId || photoBlobUrls[fileId]) return
  try {
    const res = await fileApi.download(fileId)
    const blob = res?.data instanceof Blob ? res.data : res
    if (blob instanceof Blob) {
      photoBlobUrls[fileId] = URL.createObjectURL(blob)
    }
  } catch {}
}

function parsePhotos(item) {
  if (!item?.photoUrlsJson) return []
  try {
    const arr = JSON.parse(item.photoUrlsJson)
    if (Array.isArray(arr)) {
      arr.forEach((p) => { if (p?.fileId) ensurePhotoBlob(p.fileId) })
      return arr
    }
  } catch {}
  return []
}

const previewDlg = reactive({ visible: false, url: '' })
async function previewPhoto(fileId) {
  await ensurePhotoBlob(fileId)
  previewDlg.url = photoBlobUrls[fileId] || ''
  previewDlg.visible = true
}

// ---- 数据加载 ----
async function loadInspectors() {
  inspectorsLoading.value = true
  try {
    const [scoped, all] = await Promise.all([
      routineInspectionApi.inspectors({ moduleType: props.moduleType, onlyActive: true }),
      routineInspectionApi.inspectors({})
    ])
    inspectors.value = scoped || []
    allInspectors.value = all || []
  } finally {
    inspectorsLoading.value = false
  }
}

async function loadTasks() {
  tasksLoading.value = true
  try {
    taskList.value = await routineInspectionApi.tasks({
      moduleType: props.moduleType,
      date: taskDate.value,
      status: filterStatus.value || undefined,
      inspectorId: filterInspectorId.value || undefined
    }) || []
  } finally {
    tasksLoading.value = false
  }
}

async function loadTemplates() {
  templatesLoading.value = true
  try {
    templateList.value = await routineInspectionApi.templates(props.moduleType) || []
  } finally {
    templatesLoading.value = false
  }
}

// ---- 任务打卡抽屉 ----
const drawerVisible = ref(false)
const currentTask = ref(null)
const selectedTaskInspectorIds = ref([])
const assigningInspectors = ref(false)
const drawerTitle = computed(() => currentTask.value ? `${moduleMeta.value.title} · 现场拍照打卡` : '现场拍照打卡')
const resolvedInspectorName = computed(() => {
  const savedName = String(currentTask.value?.task?.inspectorName || '').trim()
  if (savedName) return savedName
  if (!selectedTaskInspectorIds.value.length) return ''
  const byId = new Map((inspectors.value || []).map((i) => [Number(i.id), i]))
  return selectedTaskInspectorIds.value
    .map((id) => byId.get(Number(id))?.name)
    .filter(Boolean)
    .join('、')
})
const hasSavedInspector = computed(() => {
  if (assigningInspectors.value) return false
  const task = currentTask.value?.task
  if (!task) return false
  return selectedTaskInspectorIds.value.length > 0 || Boolean(String(task.inspectorName || '').trim())
})

function parseTaskInspectorIds(task) {
  if (!task) return []
  if (task.inspectorIds) {
    return String(task.inspectorIds).split(',').map((s) => Number(s.trim())).filter((n) => Number.isFinite(n) && n > 0)
  }
  return task.inspectorId ? [Number(task.inspectorId)] : []
}

async function openTaskDrawer(row) {
  currentTask.value = await routineInspectionApi.getTask(row.task.id)
  selectedTaskInspectorIds.value = parseTaskInspectorIds(currentTask.value.task)
  ;(currentTask.value.items || []).forEach((it) => parsePhotos(it))
  if (isGreening.value && !greeningPlants.value.length) loadGreeningPlants()
  drawerVisible.value = true
  if (selectedTaskInspectorIds.value.length > 0 && !String(currentTask.value?.task?.inspectorName || '').trim()) {
    onTaskInspectorsChange(selectedTaskInspectorIds.value).catch(() => {})
  }
}

async function onTaskInspectorsChange(ids) {
  if (!currentTask.value?.task?.id) return
  const task = currentTask.value.task
  const cleanIds = (ids || []).map((v) => Number(v)).filter((n) => Number.isFinite(n) && n > 0)
  if (!cleanIds.length && ((task.completedItems || 0) > 0 || task.status === 'COMPLETED')) {
    ElMessage.warning(`本班次已有现场拍照记录，不能清空${roleLabel.value}`)
    selectedTaskInspectorIds.value = parseTaskInspectorIds(task)
    return
  }
  assigningInspectors.value = true
  try {
    const updated = await routineInspectionApi.assignTaskInspectors(task.id, cleanIds)
    currentTask.value = updated
    selectedTaskInspectorIds.value = parseTaskInspectorIds(updated.task)
    if (cleanIds.length) {
      ElMessage.success(`已选定本班次${roleLabel.value}，可开始现场拍照打卡`)
    }
    loadTasks().catch(() => {})
  } catch (err) {
    selectedTaskInspectorIds.value = parseTaskInspectorIds(currentTask.value.task)
    throw err
  } finally {
    assigningInspectors.value = false
  }
}

const captureDlg = reactive({
  visible: false,
  item: null,
  result: 'NORMAL',
  issueCategory: '',
  issueDesc: '',
  capturedBy: '',
  photos: [],
  submitting: false
})

async function openCaptureDialog(item) {
  if (assigningInspectors.value) {
    return ElMessage.warning(`正在保存本班次${roleLabel.value}，请稍候...`)
  }
  if (!hasSavedInspector.value) {
    return ElMessage.warning(`必须先在上方选定本班次${roleLabel.value}后才能现场拍照打卡`)
  }
  // 若已选中巡检人但服务端尚未同步姓名，打开相机前自动补存一次，确保拍照与水印人名完全一致
  if (selectedTaskInspectorIds.value.length > 0 && !String(currentTask.value?.task?.inspectorName || '').trim()) {
    try {
      await onTaskInspectorsChange(selectedTaskInspectorIds.value)
    } catch {
      return
    }
  }
  captureDlg.item = item
  captureDlg.result = item.result === 'ABNORMAL' ? 'ABNORMAL' : 'NORMAL'
  captureDlg.issueCategory = item.issueCategory || issueCategories.value[0]
  captureDlg.issueDesc = item.issueDesc || ''
  captureDlg.capturedBy = item.capturedBy || resolvedInspectorName.value || ''
  captureDlg.photos = parsePhotos(item).map((p) => ({ ...p }))
  captureDlg.visible = true
}

function onPhotoUploaded(proof) {
  captureDlg.photos.push(proof)
  ensurePhotoBlob(proof.fileId)
}

async function submitCapture() {
  if (!hasSavedInspector.value) return ElMessage.warning(`请先选定本班次${roleLabel.value}`)
  if (!captureDlg.photos.length) return ElMessage.warning('请先现场即时拍照')
  if (captureDlg.result === 'ABNORMAL' && !captureDlg.issueDesc.trim()) {
    return ElMessage.warning('发现异常时请填写问题描述')
  }
  captureDlg.submitting = true
  try {
    const res = await routineInspectionApi.captureItem(currentTask.value.task.id, captureDlg.item.id, {
      photos: captureDlg.photos,
      result: captureDlg.result,
      issueCategory: captureDlg.result === 'ABNORMAL' ? captureDlg.issueCategory : '',
      issueDesc: captureDlg.result === 'ABNORMAL' ? captureDlg.issueDesc.trim() : '',
      capturedBy: captureDlg.capturedBy || resolvedInspectorName.value || '',
      inspectorIds: selectedTaskInspectorIds.value
    })
    currentTask.value = { task: res.task, items: res.items }
    ;(res.items || []).forEach((it) => parsePhotos(it))
    captureDlg.visible = false
    if (res.autoCompleted) {
      ElMessage.success(isGreening.value ? '全部预设养护项均已完成现场拍照，系统已自动完成本次养护任务！' : '全部预设检查项均已完成现场拍照，系统已自动完成本次巡检任务！')
    } else {
      ElMessage.success('本项现场水印拍照打卡已保存')
    }
    await loadTasks()
    if (isGreening.value) loadGreeningPlants()
  } finally {
    captureDlg.submitting = false
  }
}

function convertItemToOrder(item) {
  drawerVisible.value = false
  router.push({
    path: '/property/workorder',
    query: { createFromRoutineItem: String(item.id) }
  })
}

function viewWorkOrder(item) {
  drawerVisible.value = false
  router.push({
    path: '/property/workorder',
    query: item.workOrderId ? { highlightId: String(item.workOrderId) } : {}
  })
}

// ---- 模板编辑 ----
const tplDlg = reactive({
  visible: false,
  saving: false,
  weekdayArr: ['1', '2', '3', '4', '5', '6', '7'],
  form: {},
  items: []
})

function openTemplateDialog(row) {
  if (row) {
    tplDlg.form = { monthDay: 1, ...row.template }
    tplDlg.weekdayArr = (row.template.weekdays || '1,2,3,4,5,6,7').split(',').map((s) => s.trim()).filter(Boolean)
    tplDlg.items = (row.items || []).map((i) => ({ ...i }))
  } else {
    tplDlg.form = {
      id: null,
      moduleType: props.moduleType,
      name: '',
      area: '',
      freqType: 'DAILY_SLOTS',
      intervalHours: 4,
      startTime: '09:00',
      endTime: '20:00',
      timeSlots: '09:00,15:00',
      monthDay: 1,
      status: 1,
      sortOrder: 10,
      remark: ''
    }
    tplDlg.weekdayArr = ['1', '2', '3', '4', '5', '6', '7']
    tplDlg.items = [{ itemName: '', areaPoint: '', standard: '', minPhotos: 1, plantId: null, plantName: '', careType: '' }]
  }
  if (isGreening.value && !greeningPlants.value.length) loadGreeningPlants()
  tplDlg.visible = true
}

function addTplItem() {
  tplDlg.items.push({ itemName: '', areaPoint: '', standard: '', minPhotos: 1, plantId: null, plantName: '', careType: '' })
}

async function saveTemplate() {
  if (!tplDlg.form.name?.trim()) return ElMessage.warning('请填写模板名称')
  const validItems = tplDlg.items.filter((i) => i.itemName?.trim())
  if (!validItems.length) return ElMessage.warning('请至少填写一条预设检查项')
  tplDlg.saving = true
  try {
    await routineInspectionApi.saveTemplate({
      ...tplDlg.form,
      moduleType: props.moduleType,
      weekdays: tplDlg.weekdayArr.length ? tplDlg.weekdayArr.join(',') : '1,2,3,4,5,6,7',
      items: validItems
    })
    ElMessage.success('巡检模板已保存，并已同步生成今日排班任务')
    tplDlg.visible = false
    await Promise.all([loadTemplates(), loadTasks()])
  } finally {
    tplDlg.saving = false
  }
}

async function removeTemplate(id) {
  await routineInspectionApi.deleteTemplate(id)
  ElMessage.success('已删除模板及当日关联巡检任务')
  await Promise.all([loadTemplates(), loadTasks()])
}

// ---- 巡检人管理 ----
const insDlg = reactive({
  visible: false,
  saving: false,
  bindAfterSave: false,
  scopes: ['EQUIPMENT', 'PATROL', 'CLEANING', 'GREENING'],
  form: {}
})

function openInspectorDialog(row, bindAfterSave = false) {
  insDlg.bindAfterSave = bindAfterSave
  if (row) {
    insDlg.form = { ...row }
    insDlg.scopes = !row.moduleScope || row.moduleScope === 'ALL'
      ? ['EQUIPMENT', 'PATROL', 'CLEANING', 'GREENING']
      : row.moduleScope.split(',').map((s) => s.trim()).filter(Boolean)
  } else {
    insDlg.form = { id: null, name: '', phone: '', position: '', status: 1, remark: '' }
    insDlg.scopes = [props.moduleType]
  }
  insDlg.visible = true
}

async function saveInspector() {
  if (!insDlg.form.name?.trim()) return ElMessage.warning('请填写巡检人姓名')
  insDlg.saving = true
  try {
    const scopeStr = insDlg.scopes.length >= 4 || !insDlg.scopes.length ? 'ALL' : insDlg.scopes.join(',')
    const saved = await routineInspectionApi.saveInspector({ ...insDlg.form, moduleScope: scopeStr })
    ElMessage.success('巡检人已保存')
    insDlg.visible = false
    await loadInspectors()
    if (insDlg.bindAfterSave && saved?.id && drawerVisible.value && currentTask.value?.task?.id) {
      if (!selectedTaskInspectorIds.value.includes(saved.id)) {
        selectedTaskInspectorIds.value = [...selectedTaskInspectorIds.value, saved.id]
      }
      await onTaskInspectorsChange(selectedTaskInspectorIds.value)
    }
  } finally {
    insDlg.saving = false
  }
}

async function removeInspector(id) {
  await routineInspectionApi.deleteInspector(id)
  ElMessage.success('已删除巡检人')
  await loadInspectors()
}

// ---- 监听切换 ----
watch([taskDate, filterStatus, filterInspectorId], () => {
  if (activeTab.value === 'tasks') loadTasks()
})
watch(activeTab, (tab) => {
  if (tab === 'tasks') loadTasks()
  else if (tab === 'templates') {
    if (templateSubTab.value === 'list') {
      loadTemplates()
      if (isGreening.value) loadGreeningPlants()
    } else if (templateSubTab.value === 'inspectors') {
      loadInspectors()
    }
  }
  else if (tab === 'analytics') analyticsRef.value?.refresh?.()
})
watch(templateSubTab, (sub) => {
  if (activeTab.value !== 'templates') return
  if (sub === 'list') {
    loadTemplates()
    if (isGreening.value) loadGreeningPlants()
  } else if (sub === 'inspectors') {
    loadInspectors()
  }
})
watch(() => props.moduleType, async () => {
  activeTab.value = 'tasks'
  templateSubTab.value = 'list'
  await Promise.all([loadInspectors(), loadTemplates(), loadTasks(), loadGreeningPlants()])
}, { immediate: true })

onBeforeUnmount(() => {
  Object.values(photoBlobUrls).forEach((u) => { try { URL.revokeObjectURL(u) } catch {} })
})
</script>

<style scoped>
.routine-page { display: flex; flex-direction: column; gap: 12px; }
.tpl-sub-bar {
  display: flex; align-items: center; justify-content: space-between;
  padding: 10px 14px; border-radius: 10px;
  background: var(--el-fill-color-blank); border: 1px solid var(--el-border-color-lighter);
}
.top-bar {
  display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap;
  padding: 12px 16px; border-radius: 10px; background: var(--el-fill-color-blank); border: 1px solid var(--el-border-color-lighter);
}
.top-left { display: flex; align-items: center; gap: 14px; flex-wrap: wrap; }
.mod-title { margin: 0; font-size: 16px; font-weight: 700; }
.rule-badge {
  font-size: 12px; padding: 4px 10px; border-radius: 999px;
  background: var(--el-color-danger-light-9); color: var(--el-color-danger); border: 1px solid var(--el-color-danger-light-5);
}
.filter-bar {
  display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap;
  padding: 10px 14px; border-radius: 10px; background: var(--el-fill-color-blank); border: 1px solid var(--el-border-color-lighter);
}
.f-left, .f-right { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.day-kpi { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 10px; }
.dk-card {
  padding: 10px 14px; border-radius: 10px; background: var(--el-fill-color-blank);
  border: 1px solid var(--el-border-color-lighter); display: flex; flex-direction: column; gap: 3px;
}
.dk-card span { font-size: 12px; color: var(--el-text-color-secondary); }
.dk-card strong { font-size: 22px; font-variant-numeric: tabular-nums; }
.dk-card.ok strong { color: #16a34a; }
.dk-card.red { border-color: var(--el-color-danger-light-5); background: var(--el-color-danger-light-9); }
.dk-card.red strong { color: #dc2626; }
.dk-card.warn strong { color: #d97706; }
.toolbar { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; flex-wrap: wrap; }
.tip { font-size: 12px; color: var(--el-text-color-secondary); }
.slot-main { font-weight: 700; font-size: 13px; }
.slot-sub { font-size: 11px; color: var(--el-text-color-secondary); }
.t-name { font-weight: 600; }
.t-area { font-size: 12px; color: var(--el-text-color-secondary); }
.muted { font-size: 12px; color: var(--el-text-color-secondary); }
.prog-txt { font-size: 11px; color: var(--el-text-color-secondary); margin-top: 2px; display: flex; align-items: center; gap: 6px; }
.issue-pill { color: #dc2626; font-weight: 700; }
.empty-box { text-align: center; padding: 28px 0; color: var(--el-text-color-placeholder); font-size: 13px; }
:deep(.row-incomplete) > td { background: var(--el-color-danger-light-9) !important; }
.drawer-nav-bar { display: flex; align-items: center; gap: 10px; min-width: 0; width: 100%; }
.drawer-back-btn { flex-shrink: 0; font-weight: 600; }
.drawer-nav-title { font-size: 15px; font-weight: 700; color: var(--el-text-color-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.drawer-mobile-footer { width: 100%; }
.drawer-head-card {
  display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap;
  padding: 12px 14px; border-radius: 10px; margin-bottom: 12px; border: 1px solid var(--el-border-color);
}
.drawer-head-card.red { background: var(--el-color-danger-light-9); border-color: var(--el-color-danger-light-5); }
.drawer-head-card.done { background: var(--el-color-success-light-9); border-color: var(--el-color-success-light-5); }
.dh-title { font-size: 15px; font-weight: 700; margin-bottom: 4px; }
.dh-meta { font-size: 12px; color: var(--el-text-color-regular); line-height: 1.6; }
.check-item-list { display: flex; flex-direction: column; gap: 10px; }
.ci-card {
  padding: 12px 14px; border-radius: 10px; border: 1px solid var(--el-border-color);
  background: var(--el-fill-color-blank); display: flex; flex-direction: column; gap: 8px;
}
.ci-card.unchecked { border-color: var(--el-color-danger-light-5); background: var(--el-color-danger-light-9); }
.ci-card.checked { border-color: var(--el-color-success-light-5); }
.ci-card.abnormal { border-color: var(--el-color-warning); background: var(--el-color-warning-light-9); }
.ci-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
.ci-title { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; font-size: 14px; }
.seq-badge {
  display: inline-flex; align-items: center; justify-content: center; width: 22px; height: 22px;
  border-radius: 50%; background: var(--el-color-primary); color: #fff; font-size: 12px; font-weight: 700;
}
.ci-std { font-size: 12px; color: var(--el-text-color-secondary); }
.photo-row { display: flex; align-items: flex-start; gap: 10px; flex-wrap: wrap; }
.photo-thumb {
  position: relative; width: 96px; height: 72px; border-radius: 6px; overflow: hidden;
  border: 1px solid var(--el-border-color); cursor: pointer; background: #0f172a;
  display: flex; align-items: center; justify-content: center;
}
.photo-thumb img { width: 100%; height: 100%; object-fit: cover; }
.loading-img { color: #cbd5e1; font-size: 11px; }
.del-p { position: absolute; right: 2px; top: 2px; width: 22px; height: 22px; min-width: 22px !important; min-height: 22px !important; padding: 0 !important; }
.photo-meta { font-size: 12px; color: var(--el-text-color-regular); line-height: 1.6; }
.abn-txt { color: #dc2626; font-weight: 600; }
.ci-actions { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.cap-info {
  padding: 8px 12px; border-radius: 8px; background: var(--el-fill-color-lighter);
  font-size: 12px; line-height: 1.7; margin-bottom: 10px;
}
.cap-uploaded-list { margin-top: 10px; padding-top: 8px; border-top: 1px dashed var(--el-border-color); }
.cap-uploaded-list .sub { font-size: 12px; color: var(--el-text-color-secondary); margin-bottom: 6px; }
.ins-pick-row { display: flex; align-items: center; gap: 8px; width: 100%; }
.shift-inspector-bar {
  display: flex; align-items: center; flex-wrap: wrap; gap: 8px;
  padding: 10px 12px; margin-bottom: 10px; border-radius: 8px;
  background: var(--el-fill-color-lighter); border: 1px solid var(--el-border-color);
}
.shift-inspector-bar.missing {
  background: #fffbeb; border-color: #f59e0b;
}
.req-star { color: #dc2626; margin-right: 2px; font-weight: 700; }
.plant-guide-wrap { display: flex; flex-direction: column; align-items: flex-start; gap: 6px; }
.plant-guide-card {
  width: 100%; box-sizing: border-box;
  padding: 8px 12px; border-radius: 8px;
  background: #f0fdf4; border: 1px solid #bbf7d0;
  font-size: 12px; line-height: 1.65; color: #1e293b;
  display: flex; flex-direction: column; gap: 3px;
}
.pg-tags { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 2px; }
.pg-tip { color: #92400e; background: #fffbeb; padding: 4px 8px; border-radius: 6px; margin-top: 2px; }
.cap-plant-tip {
  margin-top: 4px; padding: 5px 8px; border-radius: 6px;
  background: #f0fdf4; border: 1px solid #bbf7d0; color: #166534;
}
.sib-label { font-size: 13px; font-weight: 600; color: var(--el-text-color-primary); white-space: nowrap; }
.items-editor-head { display: flex; align-items: center; justify-content: space-between; margin: 10px 0 8px; font-size: 13px; }
.big-preview { display: flex; justify-content: center; background: #0f172a; border-radius: 8px; padding: 8px; }
.big-preview img { max-width: 100%; max-height: 75vh; object-fit: contain; }
.mobile-task-list { display: flex; flex-direction: column; gap: 10px; }
.m-task-card {
  padding: 12px 14px; border-radius: 10px; border: 1px solid var(--el-border-color);
  background: var(--el-fill-color-blank); display: flex; flex-direction: column; gap: 6px;
}
.m-task-card.red { border-color: var(--el-color-danger-light-5); background: var(--el-color-danger-light-9); }
.m-task-card.done { border-color: var(--el-color-success-light-5); background: var(--el-color-success-light-9); }
.mt-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.mt-prog { margin-top: 2px; }
.carryover-pill {
  display: inline-block; margin-left: 6px; padding: 1px 6px; border-radius: 10px;
  font-size: 11px; font-weight: 600; color: #b45309; background: #fef3c7; border: 1px solid #fcd34d;
}
.carryover-box {
  margin: 8px 0; padding: 8px 10px; border-radius: 8px;
  background: #fffbeb; border: 1px solid #f59e0b;
}
.carryover-head { font-size: 12px; font-weight: 600; color: #b45309; margin-bottom: 6px; }
.carryover-row {
  display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap;
  padding: 4px 0; border-top: 1px dashed #fde68a; font-size: 12px; color: #334155;
}
.carryover-row:first-of-type { border-top: none; padding-top: 0; }
.carryover-main { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.carryover-cat { color: #b91c1c; }
.carryover-meta { color: #64748b; }
@media (max-width: 767px) {
  .top-left { width: 100%; }
  .top-left :deep(.el-radio-group) { width: 100%; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 6px; }
  .top-left :deep(.el-radio-button),
  .top-left :deep(.el-radio-button__inner) { width: 100%; justify-content: center; border-radius: 8px !important; border: 1px solid var(--border-strong) !important; box-shadow: none !important; }
  .day-kpi { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .day-kpi > :last-child:nth-child(odd) { grid-column: 1 / -1; }
  .dk-card { padding: 10px 12px; }
  .dk-card strong { font-size: 20px; }
  .f-left, .f-right { width: 100%; }
  .f-right .el-button { flex: 1; }
}
</style>
