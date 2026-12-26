<template>
  <div class="page-container doc-page">
    <!-- 顶部 4 大分类 Tab + 快捷配置 -->
    <div class="doc-top-bar">
      <div class="cat-tabs">
        <button
          v-for="tab in CATEGORY_TABS"
          :key="tab.value"
          type="button"
          class="cat-tab-btn"
          :class="{ active: activeCategory === tab.value }"
          @click="switchCategory(tab.value)"
        >
          <span>{{ tab.label }}</span>
          <span class="cat-cnt">{{ tabCount(tab.value) }}</span>
        </button>
      </div>
      <div class="top-actions">
        <el-button size="small" @click="openTemplateManager">模板管理</el-button>
        <el-button size="small" @click="openConfigDialog">红头与文号设置</el-button>
        <el-button size="small" type="primary" @click="openDraftDialog()">
          <el-icon><Plus /></el-icon>在线起草公文
        </el-button>
      </div>
    </div>

    <!-- 线下发函 / 收函一键拖拽归档区 -->
    <div
      class="offline-drop-panel"
      :class="{ 'is-drag-over': offlineDragOver, 'is-uploading': offlineUploading }"
      @dragenter.prevent="offlineDragOver = true"
      @dragover.prevent="offlineDragOver = true"
      @dragleave="onOfflineDragLeave"
      @drop.prevent="onOfflineDrop"
    >
      <div class="od-left">
        <div class="od-title">
          <strong>线下发函 / 收函一键拖拽归档</strong>
          <el-tag size="small" type="info" effect="plain">自动按规则连续编文号</el-tag>
        </div>
        <div class="od-controls">
          <span class="od-lb">归档分类：</span>
          <el-radio-group v-model="offlineForm.category" size="small" @change="refreshOfflineNextNo">
            <el-radio-button value="TENANT_OUT">对租户发文</el-radio-button>
            <el-radio-button value="INTERNAL">内部通知</el-radio-button>
            <el-radio-button value="TENANT_IN">租户致函</el-radio-button>
            <el-radio-button value="GOV_IN">行政收函</el-radio-button>
          </el-radio-group>
          <span class="next-no-chip" v-if="offlineNextNo">下一文号：<b>{{ offlineNextNo }}</b></span>
        </div>
        <div class="od-extra-inputs">
          <el-input
            v-if="isIncomingCat(offlineForm.category)"
            v-model.trim="offlineForm.fromUnit"
            size="small"
            clearable
            :placeholder="offlineForm.category === 'GOV_IN' ? '来文行政单位（如：花都区消防救援大队/街道办，选填）' : '致函租户名称（选填）'"
            style="width: 280px"
          />
          <el-input
            v-else
            v-model.trim="offlineForm.recipient"
            size="small"
            clearable
            :placeholder="offlineForm.category === 'TENANT_OUT' ? '主送租户（选填）' : '主送部门（选填）'"
            style="width: 220px"
          />
          <el-input
            v-if="isIncomingCat(offlineForm.category)"
            v-model.trim="offlineForm.origDocNo"
            size="small"
            clearable
            placeholder="对方原文号（选填）"
            style="width: 180px"
          />
        </div>
      </div>

      <div class="od-drop-box" @click="offlineFileInput?.click()">
        <input
          ref="offlineFileInput"
          type="file"
          multiple
          accept=".pdf,.doc,.docx,.jpg,.jpeg,.png,.webp,.zip,.rar"
          style="display: none"
          @change="onOfflineFilePicked"
        />
        <div class="od-drop-icon">{{ offlineUploading ? '⏳' : '📤' }}</div>
        <div class="od-drop-text">
          <template v-if="offlineUploading">正在上传并自动编号归档…</template>
          <template v-else>将盖章扫描件 / 对方来函拖拽到这里，或<em>点击选择文件</em>（支持多份批量拖入）</template>
        </div>
      </div>
    </div>

    <!-- 查询区 -->
    <div class="search-bar">
      <el-form :inline="true" :model="query" size="small">
        <el-form-item label="关键词">
          <el-input v-model.trim="query.keyword" placeholder="文号 / 标题 / 租户 / 来文单位" clearable style="width: 220px" @keyup.enter="search" />
        </el-form-item>
        <el-form-item label="录入方式">
          <el-select v-model="query.sourceMode" placeholder="全部" clearable style="width: 120px">
            <el-option label="在线红头起草" value="ONLINE" />
            <el-option label="线下拖拽上传" value="OFFLINE" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 115px">
            <el-option label="草稿" :value="1" />
            <el-option label="待处理" :value="2" />
            <el-option label="已签发" :value="3" />
            <el-option label="已归档" :value="4" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search"><el-icon><Search /></el-icon>查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </div>

    <!-- 表格区 -->
    <div class="table-card">
      <el-table :data="list" v-loading="loading" border stripe size="small">
        <el-table-column type="index" label="序号" width="54" align="center" />
        <el-table-column prop="docNo" label="文号" width="185" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="doc-no-txt">{{ row.docNo || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="业务分类" width="112" align="center">
          <template #default="{ row }">
            <el-tag :type="categoryMeta(row.category).tag" size="small" effect="plain">
              {{ categoryMeta(row.category).label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="公文标题" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="title-cell">
              <el-tag size="small" :type="row.sourceMode === 'OFFLINE' ? 'info' : 'danger'" effect="light" class="mode-mini">
                {{ row.sourceMode === 'OFFLINE' ? '线下' : '红头' }}
              </el-tag>
              <span class="title-txt">{{ row.title }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="主送 / 来文单位" min-width="155" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ isIncomingCat(row.category) ? (row.fromUnit || '—') : (row.recipient || row.fromUnit || '—') }}</span>
            <div v-if="row.origDocNo" class="sub-line">原文号：{{ row.origDocNo }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="docDate" label="日期" width="102" align="center" />
        <el-table-column label="附件" width="70" align="center">
          <template #default="{ row }">
            <el-button v-if="row.attachmentCount > 0" link type="primary" size="small" @click="openView(row)">
              📎 {{ row.attachmentCount }}
            </el-button>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="84" align="center">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status, row.category) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="signBy" label="签发/经办" width="90" show-overflow-tooltip />
        <el-table-column label="操作" width="295" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="!isIncomingCat(row.category) && row.content"
              link
              type="danger"
              size="small"
              @click="openRedHeaderExport(row)"
            >红头导出</el-button>
            <el-button link type="primary" size="small" @click="openView(row)">详情</el-button>
            <el-button link type="primary" size="small" @click="openDraftDialog(row)">编辑</el-button>
            <el-popconfirm v-if="row.status === 1 && !isIncomingCat(row.category)" title="确认立即签发生效？" @confirm="doAction(row, 'sign')">
              <template #reference><el-button link type="success" size="small">签发生效</el-button></template>
            </el-popconfirm>
            <el-button
              v-if="isIncomingCat(row.category)"
              link
              type="warning"
              size="small"
              @click="openReplyDraft(row)"
            >复函</el-button>
            <el-popconfirm v-if="row.status === 2 || row.status === 3" title="确认办结归档？" @confirm="doAction(row, 'archive')">
              <template #reference><el-button link type="info" size="small">归档</el-button></template>
            </el-popconfirm>
            <el-popconfirm title="确认删除该公文？" @confirm="remove(row.id)">
              <template #reference><el-button link type="danger" size="small">删除</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        class="pager"
        background
        layout="total, prev, pager, next, sizes"
        :total="total"
        v-model:current-page="query.pageNo"
        v-model:page-size="query.pageSize"
        :page-sizes="[10, 20, 50]"
        @change="load"
      />
    </div>

    <!-- 在线起草 / 编辑弹窗（左右分栏：左侧表单 + 右侧国标红头公文实时预览） -->
    <el-dialog
      v-model="draftDlg.visible"
      :title="form.id ? `编辑公文 · ${form.docNo || ''}` : '在线起草 / 登记公文'"
      :width="showLiveRedPreview ? '1140px' : '680px'"
      top="3vh"
      destroy-on-close
      append-to-body
    >
      <div class="draft-layout" :class="{ 'has-preview': showLiveRedPreview }">
        <el-form :model="form" label-width="92px" ref="formRef" :rules="rules" size="small" class="draft-form">
          <el-form-item label="业务分类" prop="category">
            <el-radio-group v-model="form.category" @change="onDraftCategoryChange">
              <el-radio-button value="TENANT_OUT">对租户发文</el-radio-button>
              <el-radio-button value="INTERNAL">内部通知</el-radio-button>
              <el-radio-button value="TENANT_IN">租户致函</el-radio-button>
              <el-radio-button value="GOV_IN">行政收函</el-radio-button>
            </el-radio-group>
          </el-form-item>

          <!-- 仅对租户发文 & 内部通知提供固定模板选择 -->
          <el-form-item v-if="!isIncomingCat(form.category)" label="套用模板">
            <div class="tpl-pick-row">
              <el-select
                v-model="form.templateId"
                clearable
                filterable
                placeholder="选择固定公文模板（一键填充标题与规范正文）"
                style="flex: 1"
                @change="applyTemplate"
              >
                <el-option v-for="t in currentCategoryTemplates" :key="t.id" :label="t.name" :value="t.id" />
              </el-select>
            </div>
          </el-form-item>

          <el-row :gutter="12">
            <el-col :span="14">
              <el-form-item label="公文编号" prop="docNo">
                <el-input v-model.trim="form.docNo" placeholder="留空自动生成规则文号">
                  <template #append>
                    <el-button @click="refreshFormNextNo">自动编号</el-button>
                  </template>
                </el-input>
              </el-form-item>
            </el-col>
            <el-col :span="10">
              <el-form-item :label="isIncomingCat(form.category) ? '收文日期' : '成文日期'">
                <el-date-picker v-model="form.docDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
              </el-form-item>
            </el-col>
          </el-row>

          <el-form-item label="公文标题" prop="title">
            <el-input v-model="form.title" placeholder="请输入公文标题" />
          </el-form-item>

          <template v-if="isIncomingCat(form.category)">
            <el-row :gutter="12">
              <el-col :span="12">
                <el-form-item :label="form.category === 'GOV_IN' ? '来文单位' : '致函租户'">
                  <el-select
                    v-if="form.category === 'TENANT_IN'"
                    v-model="form.fromUnit"
                    filterable
                    allow-create
                    default-first-option
                    clearable
                    placeholder="选择或输入致函租户名称"
                    style="width: 100%"
                  >
                    <el-option v-for="tn in tenantOptions" :key="tn" :label="tn" :value="tn" />
                  </el-select>
                  <el-input v-else v-model="form.fromUnit" placeholder="如：花都区消防救援大队 / 街道办 / 供电局" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="对方原文号">
                  <el-input v-model="form.origDocNo" placeholder="对方来函自带文号（选填）" />
                </el-form-item>
              </el-col>
            </el-row>
            <el-form-item label="处理截止日">
              <el-date-picker v-model="form.deadline" type="date" value-format="YYYY-MM-DD" clearable placeholder="需要回复/办结的截止日期（选填）" style="width: 220px" />
            </el-form-item>
          </template>

          <template v-else>
            <el-row :gutter="12">
              <el-col :span="12">
                <el-form-item :label="form.category === 'TENANT_OUT' ? '主送租户' : '主送部门'">
                  <el-select
                    v-if="form.category === 'TENANT_OUT'"
                    v-model="form.recipient"
                    filterable
                    allow-create
                    default-first-option
                    clearable
                    placeholder="选择租户或输入「园区全体租户」"
                    style="width: 100%"
                  >
                    <el-option label="园区全体租户" value="园区全体租户" />
                    <el-option label="园区各承租单位" value="园区各承租单位" />
                    <el-option v-for="tn in tenantOptions" :key="tn" :label="tn" :value="tn" />
                  </el-select>
                  <el-input v-else v-model="form.recipient" placeholder="如：园区各部门、全体员工" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="红头/落款">
                  <el-input v-model="form.redHeaderOrg" placeholder="DIPARK数智云仓产业园物业服务中心" />
                </el-form-item>
              </el-col>
            </el-row>

            <el-form-item label="电子印章">
              <el-select v-model="form.sealId" clearable placeholder="不加盖（线下打印盖实体章）；若发微信电子版可选印章" style="width: 100%">
                <el-option v-for="s in seals" :key="s.id" :label="s.name" :value="s.id" />
              </el-select>
            </el-form-item>
          </template>

          <el-form-item :label="isIncomingCat(form.category) ? '内容摘要' : '公文正文'">
            <el-input
              v-model="form.content"
              type="textarea"
              :rows="showLiveRedPreview ? 11 : 5"
              :placeholder="isIncomingCat(form.category) ? '填写来函核心要点或处理意见（选填）' : '可直接编辑正文内容，右侧实时预览国标红头公文效果'"
            />
          </el-form-item>

          <el-form-item label="备注">
            <el-input v-model="form.remark" placeholder="内部备注（不会打印在红头正文中）" />
          </el-form-item>

          <el-form-item label="附件/扫描件">
            <FileUpload v-model="attachFiles" biz-type="oa_document" :biz-id="form.id" />
          </el-form-item>
        </el-form>

        <!-- 右侧实时红头公文预览 -->
        <div v-if="showLiveRedPreview" class="live-preview-pane">
          <div class="lp-bar">
            <span>国标红头公文实时预览</span>
            <span class="lp-tip">保存后支持一键导出高清 PNG 图片或 A4 PDF</span>
          </div>
          <div class="red-paper-scroll">
            <div class="red-paper preview-scale">
              <div class="rp-header">
                <div v-for="(line, idx) in formatRedHeaderLines(form.redHeaderOrg || docConfig.redHeaderOrg)" :key="idx">{{ line }}</div>
              </div>
              <div class="rp-doc-no">{{ form.docNo || 'DP租发〔2026〕001号' }}</div>
              <div class="rp-red-line" />
              <h2 class="rp-title">{{ form.title || '（请填写公文标题）' }}</h2>
              <div class="rp-body">{{ form.content || '（请从左侧选择固定模板或填写正文内容）' }}</div>
              <div class="rp-sign-wrap">
                <div class="rp-sign-box">
                  <img v-if="selectedDraftSeal?.imageData" :src="selectedDraftSeal.imageData" class="rp-seal-img" alt="电子章" />
                  <div class="rp-sign-org">{{ form.redHeaderOrg || docConfig.signOrg || 'DIPARK数智云仓产业园物业服务中心' }}</div>
                  <div class="rp-sign-date">{{ formatChineseDate(form.docDate) }}</div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>

      <template #footer>
        <el-button @click="draftDlg.visible = false">取消</el-button>
        <el-button :loading="saving" @click="submitDraft(false)">
          {{ isIncomingCat(form.category) ? '保存登记' : '保存草稿' }}
        </el-button>
        <el-button
          v-if="!isIncomingCat(form.category)"
          type="primary"
          :loading="saving"
          @click="submitDraft(true)"
        >直接签发生效</el-button>
      </template>
    </el-dialog>

    <!-- 红头公文正式预览与高清 PNG / PDF 导出弹窗 -->
    <el-dialog
      v-model="exportDlg.visible"
      title="正式红头公文 · 导出高清图片 / PDF"
      width="820px"
      top="3vh"
      destroy-on-close
      append-to-body
    >
      <div v-if="exportDlg.doc" class="export-toolbar">
        <div class="et-left">
          <span class="et-lb">电子章：</span>
          <el-select v-model="exportDlg.sealId" clearable size="small" placeholder="不加盖（打印盖实体章）" style="width: 210px">
            <el-option v-for="s in seals" :key="s.id" :label="s.name" :value="s.id" />
          </el-select>
        </div>
        <div class="et-right">
          <el-button size="small" type="success" :loading="exporting" @click="exportRedHeaderImage">
            下载高清图片 (PNG)
          </el-button>
          <el-button size="small" type="primary" :loading="exporting" @click="exportRedHeaderPdf">
            导出正式 PDF
          </el-button>
        </div>
      </div>

      <div v-if="exportDlg.doc" class="export-paper-stage">
        <div ref="exportPaperRef" class="red-paper export-paper">
          <div class="rp-header">
            <div v-for="(line, idx) in formatRedHeaderLines(exportDlg.doc.redHeaderOrg || docConfig.redHeaderOrg)" :key="idx">{{ line }}</div>
          </div>
          <div class="rp-doc-no">{{ exportDlg.doc.docNo }}</div>
          <div class="rp-red-line" />
          <h2 class="rp-title">{{ exportDlg.doc.title }}</h2>
          <div class="rp-body">{{ exportDlg.doc.content }}</div>
          <div class="rp-sign-wrap">
            <div class="rp-sign-box">
              <img v-if="selectedExportSeal?.imageData" :src="selectedExportSeal.imageData" class="rp-seal-img" alt="电子章" />
              <div class="rp-sign-org">{{ exportDlg.doc.redHeaderOrg || docConfig.signOrg || 'DIPARK数智云仓产业园物业服务中心' }}</div>
              <div class="rp-sign-date">{{ formatChineseDate(exportDlg.doc.docDate) }}</div>
            </div>
          </div>
        </div>
      </div>
    </el-dialog>

    <!-- 公文详情抽屉 -->
    <el-drawer v-model="viewer.visible" title="公文详情与附件" size="540px" append-to-body>
      <template v-if="viewer.row">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="文号"><strong>{{ viewer.row.docNo }}</strong></el-descriptions-item>
          <el-descriptions-item label="业务分类">
            <el-tag :type="categoryMeta(viewer.row.category).tag" size="small">{{ categoryMeta(viewer.row.category).label }}</el-tag>
            <el-tag size="small" type="info" effect="plain" style="margin-left: 6px">
              {{ viewer.row.sourceMode === 'OFFLINE' ? '线下拖拽归档' : '在线起草' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="标题">{{ viewer.row.title }}</el-descriptions-item>
          <el-descriptions-item :label="isIncomingCat(viewer.row.category) ? '来文单位' : '主送对象'">
            {{ isIncomingCat(viewer.row.category) ? (viewer.row.fromUnit || '—') : (viewer.row.recipient || '—') }}
          </el-descriptions-item>
          <el-descriptions-item v-if="viewer.row.origDocNo" label="对方原文号">{{ viewer.row.origDocNo }}</el-descriptions-item>
          <el-descriptions-item label="日期">{{ viewer.row.docDate || '—' }}</el-descriptions-item>
          <el-descriptions-item v-if="viewer.row.deadline" label="处理截止">{{ viewer.row.deadline }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="statusType(viewer.row.status)" size="small">{{ statusText(viewer.row.status, viewer.row.category) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="签发/经办">{{ viewer.row.signBy || '—' }} {{ viewer.row.signTime ? `(${viewer.row.signTime})` : '' }}</el-descriptions-item>
          <el-descriptions-item v-if="viewer.row.remark" label="备注">{{ viewer.row.remark }}</el-descriptions-item>
        </el-descriptions>

        <div v-if="viewer.row.content" class="content-block">
          <div class="content-label">公文正文</div>
          <div class="content-body">{{ viewer.row.content }}</div>
        </div>

        <div class="content-block">
          <div class="content-label">附件 / 盖章扫描件（{{ viewer.files.length }} 份）</div>
          <ul v-if="viewer.files.length" class="viewer-file-list">
            <li v-for="f in viewer.files" :key="f.id" class="vf-item">
              <span class="vf-name">{{ f.originalName }}</span>
              <el-button link type="primary" size="small" @click="previewFile(f)">预览</el-button>
              <el-button link type="primary" size="small" @click="downloadFile(f)">下载</el-button>
            </li>
          </ul>
          <div v-else class="muted" style="font-size: 12.5px">暂无附件（可在「编辑」中补传盖章扫描件或租户签收联）</div>
        </div>
      </template>
    </el-drawer>

    <!-- 模板管理弹窗 -->
    <el-dialog v-model="tplDlg.visible" title="公文固定模板库管理" width="840px" append-to-body>
      <div class="tpl-mgr-top">
        <el-radio-group v-model="tplDlg.filterCat" size="small">
          <el-radio-button value="TENANT_OUT">对租户发文模板</el-radio-button>
          <el-radio-button value="INTERNAL">内部通知模板</el-radio-button>
        </el-radio-group>
        <el-button size="small" type="primary" @click="openTplEdit()">+ 新增模板</el-button>
      </div>
      <el-table :data="filteredTemplates" size="small" border stripe max-height="400">
        <el-table-column prop="name" label="模板名称" width="180" />
        <el-table-column prop="titleTemplate" label="默认标题" min-width="200" show-overflow-tooltip />
        <el-table-column prop="defaultRecipient" label="默认主送" width="140" show-overflow-tooltip />
        <el-table-column label="操作" width="120" align="center">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openTplEdit(row)">编辑</el-button>
            <el-popconfirm title="确认删除该模板？" @confirm="deleteTpl(row.id)">
              <template #reference><el-button link type="danger" size="small">删除</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <el-dialog v-model="tplEditDlg.visible" :title="tplEditForm.id ? '编辑模板' : '新增公文模板'" width="640px" append-to-body>
      <el-form :model="tplEditForm" label-width="88px" size="small">
        <el-form-item label="适用分类">
          <el-radio-group v-model="tplEditForm.category">
            <el-radio value="TENANT_OUT">对租户发文</el-radio>
            <el-radio value="INTERNAL">内部通知</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="模板名称"><el-input v-model="tplEditForm.name" placeholder="如：消防隐患整改通知书" /></el-form-item>
        <el-form-item label="默认标题">
          <div style="width: 100%">
            <el-input v-model="tplEditForm.titleTemplate" placeholder="公文默认标题" />
            <div style="font-size: 11.5px; color: #64748b; margin-top: 4px; line-height: 1.4">
              支持占位符：<code>【XXXX年XX月】</code>、<code>【费用类别】</code>（滞纳金函/催款函会自动替换为租金、物业管理费或水电及垃圾费）
            </div>
          </div>
        </el-form-item>
        <el-form-item label="默认主送"><el-input v-model="tplEditForm.defaultRecipient" placeholder="如：园区全体租户" /></el-form-item>
        <el-form-item label="正文模板"><el-input v-model="tplEditForm.contentTemplate" type="textarea" :rows="9" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="tplEditDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="tplEditDlg.saving" @click="saveTpl">保存模板</el-button>
      </template>
    </el-dialog>

    <!-- 红头与文号规则配置弹窗 -->
    <el-dialog v-model="cfgDlg.visible" title="公文红头与自动编号规则配置" width="560px" append-to-body>
      <el-form :model="cfgForm" label-width="130px" size="small">
        <el-form-item label="正式红头名称">
          <el-input v-model="cfgForm.redHeaderOrg" placeholder="DIPARK数智云仓产业园物业服务中心" />
        </el-form-item>
        <el-form-item label="正式落款单位">
          <el-input v-model="cfgForm.signOrg" placeholder="DIPARK数智云仓产业园物业服务中心" />
        </el-form-item>
        <el-divider content-position="left">4 大分类文号前缀（自动按〔年份〕001号 递增）</el-divider>
        <el-form-item label="对租户发文前缀"><el-input v-model="cfgForm.prefixTenantOut" placeholder="DP租发" /></el-form-item>
        <el-form-item label="内部通知前缀"><el-input v-model="cfgForm.prefixInternal" placeholder="DP内通" /></el-form-item>
        <el-form-item label="租户致函前缀"><el-input v-model="cfgForm.prefixTenantIn" placeholder="DP租函" /></el-form-item>
        <el-form-item label="行政收函前缀"><el-input v-model="cfgForm.prefixGovIn" placeholder="DP政函" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cfgDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="cfgDlg.saving" @click="saveConfig">保存配置</el-button>
      </template>
    </el-dialog>

    <FilePreviewDialog v-model="filePreview.visible" :file="filePreview.file" />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus, Search } from '@element-plus/icons-vue'
import html2canvas from 'html2canvas'
import { jsPDF } from 'jspdf'
import { documentApi, sealApi } from '@/api/oa'
import { leaseFeeApi } from '@/api/energy'
import { fileApi } from '@/api/file'
import { startFileDownload } from '@/utils/fileDownload'
import { parkToday } from '@/utils/parkDate'
import FileUpload from '@/components/FileUpload.vue'
import FilePreviewDialog from '@/views/energy/components/FilePreviewDialog.vue'

const CATEGORY_TABS = [
  { value: 'ALL', label: '全部公文' },
  { value: 'TENANT_OUT', label: '对租户发文' },
  { value: 'INTERNAL', label: '内部通知' },
  { value: 'TENANT_IN', label: '租户致函' },
  { value: 'GOV_IN', label: '行政收函' }
]

const CATEGORY_META = {
  TENANT_OUT: { label: '对租户发文', tag: 'primary' },
  INTERNAL: { label: '内部通知', tag: 'success' },
  TENANT_IN: { label: '租户致函', tag: 'warning' },
  GOV_IN: { label: '行政收函', tag: 'danger' }
}

function categoryMeta(cat) {
  return CATEGORY_META[cat] || CATEGORY_META.TENANT_OUT
}
function isIncomingCat(cat) {
  return cat === 'TENANT_IN' || cat === 'GOV_IN'
}

function statusText(v, cat) {
  if (v === 1) return '草稿'
  if (v === 2) return isIncomingCat(cat) ? '待处理' : '待核稿'
  if (v === 3) return '已签发'
  if (v === 4) return '已归档'
  return '—'
}
function statusType(v) {
  if (v === 1) return 'info'
  if (v === 2) return 'warning'
  if (v === 3) return 'success'
  if (v === 4) return ''
  return 'info'
}

const activeCategory = ref('ALL')
const stats = ref({ all: 0, TENANT_OUT: 0, INTERNAL: 0, TENANT_IN: 0, GOV_IN: 0, pendingHandle: 0 })
const loading = ref(false)
const list = ref([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, keyword: '', sourceMode: null, status: null })

const docConfig = ref({
  redHeaderOrg: 'DIPARK数智云仓产业园物业服务中心',
  signOrg: 'DIPARK数智云仓产业园物业服务中心',
  prefixTenantOut: 'DP租发',
  prefixInternal: 'DP内通',
  prefixTenantIn: 'DP租函',
  prefixGovIn: 'DP政函'
})
const templates = ref([])
const seals = ref([])
const tenantOptions = ref([])

function tabCount(val) {
  if (val === 'ALL') return stats.value.all || 0
  return stats.value[val] || 0
}

function switchCategory(cat) {
  activeCategory.value = cat
  if (cat !== 'ALL') {
    offlineForm.category = cat
    refreshOfflineNextNo()
  }
  query.pageNo = 1
  load()
}

async function load() {
  loading.value = true
  try {
    const params = {
      ...query,
      category: activeCategory.value === 'ALL' ? undefined : activeCategory.value
    }
    const res = await documentApi.page(params)
    list.value = res?.records || []
    total.value = res?.total || 0
  } finally {
    loading.value = false
  }
}

async function loadStats() {
  try { stats.value = (await documentApi.stats()) || stats.value } catch {}
}

async function loadMeta() {
  try { docConfig.value = (await documentApi.getConfig()) || docConfig.value } catch {}
  try { templates.value = (await documentApi.listTemplates()) || [] } catch {}
  try { seals.value = (await sealApi.list()) || [] } catch {}
  try {
    const contracts = (await leaseFeeApi.contracts(false)) || []
    tenantOptions.value = [...new Set(contracts.map((c) => c.tenantName).filter(Boolean))]
  } catch {}
}

function search() { query.pageNo = 1; load() }
function reset() {
  Object.assign(query, { pageNo: 1, keyword: '', sourceMode: null, status: null })
  load()
}

// ---- 线下拖拽上传自动编号归档 ----
const offlineForm = reactive({ category: 'TENANT_IN', fromUnit: '', recipient: '', origDocNo: '' })
const offlineNextNo = ref('')
const offlineDragOver = ref(false)
const offlineUploading = ref(false)
const offlineFileInput = ref(null)

async function refreshOfflineNextNo() {
  try {
    const res = await documentApi.nextNo(offlineForm.category)
    offlineNextNo.value = res?.docNo || ''
  } catch {
    offlineNextNo.value = ''
  }
}

function onOfflineDragLeave(ev) {
  const rect = ev.currentTarget?.getBoundingClientRect?.()
  if (rect && ev.clientX > rect.left && ev.clientX < rect.right && ev.clientY > rect.top && ev.clientY < rect.bottom) return
  offlineDragOver.value = false
}

async function onOfflineDrop(ev) {
  offlineDragOver.value = false
  const files = Array.from(ev?.dataTransfer?.files || [])
  if (files.length) await handleOfflineFiles(files)
}

async function onOfflineFilePicked(ev) {
  const files = Array.from(ev?.target?.files || [])
  if (offlineFileInput.value) offlineFileInput.value.value = ''
  if (files.length) await handleOfflineFiles(files)
}

async function handleOfflineFiles(files) {
  offlineUploading.value = true
  try {
    const createdNos = []
    for (const f of files) {
      const fd = new FormData()
      fd.append('file', f)
      fd.append('category', offlineForm.category)
      if (offlineForm.fromUnit) fd.append('fromUnit', offlineForm.fromUnit)
      if (offlineForm.recipient) fd.append('recipient', offlineForm.recipient)
      if (offlineForm.origDocNo) fd.append('origDocNo', offlineForm.origDocNo)
      const doc = await documentApi.offlineUpload(fd)
      if (doc?.docNo) createdNos.push(doc.docNo)
    }
    ElMessage.success(`已归档 ${createdNos.length} 份线下公文，自动编号：${createdNos.join('、')}`)
    offlineForm.origDocNo = ''
    await Promise.all([load(), loadStats(), refreshOfflineNextNo()])
  } catch (e) {
    ElMessage.error(e?.message || '线下公文上传失败')
  } finally {
    offlineUploading.value = false
  }
}

// ---- 在线起草 / 编辑弹窗 ----
const draftDlg = reactive({ visible: false })
const formRef = ref()
const saving = ref(false)
const attachFiles = ref([])
const form = reactive({
  id: null, docNo: '', title: '', category: 'TENANT_OUT', sourceMode: 'ONLINE',
  fromUnit: '', recipient: '', origDocNo: '', templateId: null,
  docDate: parkToday(), deadline: null, redHeaderOrg: '', sealId: null,
  replyToId: null, remark: '', content: '', status: 1
})
const rules = {
  category: [{ required: true, message: '请选择业务分类', trigger: 'change' }],
  title: [{ required: true, message: '请输入公文标题', trigger: 'blur' }]
}

const currentCategoryTemplates = computed(() =>
  (templates.value || []).filter((t) => t.category === form.category)
)
const showLiveRedPreview = computed(() => !isIncomingCat(form.category))
const selectedDraftSeal = computed(() => seals.value.find((s) => String(s.id) === String(form.sealId)) || null)

async function openDraftDialog(row = null) {
  attachFiles.value = []
  if (row) {
    Object.assign(form, {
      id: row.id,
      docNo: row.docNo || '',
      title: row.title || '',
      category: row.category || 'TENANT_OUT',
      sourceMode: row.sourceMode || 'ONLINE',
      fromUnit: row.fromUnit || '',
      recipient: row.recipient || '',
      origDocNo: row.origDocNo || '',
      templateId: row.templateId || null,
      docDate: row.docDate || parkToday(),
      deadline: row.deadline || null,
      redHeaderOrg: row.redHeaderOrg || docConfig.value.redHeaderOrg,
      sealId: row.sealId || null,
      replyToId: row.replyToId || null,
      remark: row.remark || '',
      content: row.content || '',
      status: row.status || 1
    })
    try { attachFiles.value = (await fileApi.list('oa_document', row.id)) || [] } catch {}
  } else {
    const defCat = activeCategory.value !== 'ALL' ? activeCategory.value : 'TENANT_OUT'
    Object.assign(form, {
      id: null, docNo: '', title: '', category: defCat, sourceMode: 'ONLINE',
      fromUnit: isIncomingCat(defCat) ? '' : docConfig.value.signOrg,
      recipient: '', origDocNo: '', templateId: null,
      docDate: parkToday(), deadline: null, redHeaderOrg: docConfig.value.redHeaderOrg,
      sealId: null, replyToId: null, remark: '', content: '', status: isIncomingCat(defCat) ? 2 : 1
    })
    await refreshFormNextNo()
  }
  draftDlg.visible = true
}

async function openReplyDraft(srcRow) {
  await openDraftDialog(null)
  form.category = 'TENANT_OUT'
  form.replyToId = srcRow.id
  form.recipient = srcRow.fromUnit || ''
  form.title = `关于「${srcRow.title}」的复函`
  form.content = `${srcRow.fromUnit || '贵司'}：\n\n    贵单位来函（编号：${srcRow.docNo}${srcRow.origDocNo ? `，原文号：${srcRow.origDocNo}` : ''}）已收悉。经园区物业服务中心研究，现函复如下：\n\n    一、【请填写具体复函意见】。\n\n    特此函复。`
  await refreshFormNextNo()
}

async function onDraftCategoryChange() {
  form.templateId = null
  if (!form.id) {
    await refreshFormNextNo()
  }
}

async function refreshFormNextNo() {
  try {
    const yearVal = form.docDate ? Number(String(form.docDate).slice(0, 4)) : undefined
    const res = await documentApi.nextNo(form.category, yearVal)
    if (res?.docNo) form.docNo = res.docNo
  } catch {}
}

function applyTemplate(tplId) {
  const t = templates.value.find((x) => String(x.id) === String(tplId))
  if (!t) return
  if (!form.title || form.title.includes('【')) form.title = t.titleTemplate
  if (!form.recipient && t.defaultRecipient) form.recipient = t.defaultRecipient
  form.content = t.contentTemplate
}

async function submitDraft(immediateSign) {
  await formRef.value.validate()
  saving.value = true
  try {
    const payload = {
      ...form,
      status: immediateSign ? 3 : (form.id ? form.status : (isIncomingCat(form.category) ? 2 : 1))
    }
    let savedId = form.id
    if (form.id) {
      await documentApi.update(payload)
    } else {
      const created = await documentApi.add(payload)
      savedId = created?.id || created
    }
    const pendingIds = (attachFiles.value || []).filter((f) => f && f.id && !f.bizId).map((f) => f.id)
    if (savedId && pendingIds.length) {
      try { await fileApi.attach('oa_document', savedId, pendingIds) } catch {}
    }
    ElMessage.success(immediateSign ? '公文已签发生效' : '公文已保存')
    draftDlg.visible = false
    await Promise.all([load(), loadStats(), refreshOfflineNextNo()])
  } finally {
    saving.value = false
  }
}

async function remove(id) {
  await documentApi.remove(id)
  ElMessage.success('已删除')
  await Promise.all([load(), loadStats(), refreshOfflineNextNo()])
}

const actionMap = { review: documentApi.review, sign: documentApi.sign, archive: documentApi.archive }
const actionMsg = { review: '已提交待处理', sign: '已签发生效', archive: '已办结归档' }
async function doAction(row, action) {
  await actionMap[action](row.id)
  ElMessage.success(actionMsg[action])
  await Promise.all([load(), loadStats()])
}

// ---- 红头公文正式预览与 PNG / PDF 导出 ----
const exportDlg = reactive({ visible: false, doc: null, sealId: null })
const exportPaperRef = ref(null)
const exporting = ref(false)
const selectedExportSeal = computed(() => seals.value.find((s) => String(s.id) === String(exportDlg.sealId)) || null)

function openRedHeaderExport(row) {
  exportDlg.doc = row
  exportDlg.sealId = row.sealId || null
  exportDlg.visible = true
}

// 红头抬头智能均衡分行（在线起草预览与正式导出保持完全一致，杜绝末尾单字「件」孤立换行）
function formatRedHeaderLines(orgRaw) {
  const base = String(orgRaw || 'DIPARK数智云仓产业园物业服务中心').trim()
  const full = base.endsWith('文件') ? base : `${base}文件`
  if (full.length <= 13) return [full]
  const semanticSuffixes = ['服务中心文件', '管理中心文件', '委员会文件', '指挥部文件', '办公室文件', '有限公司文件']
  for (const suffix of semanticSuffixes) {
    const idx = full.lastIndexOf(suffix)
    if (idx >= 5) {
      return [full.slice(0, idx), full.slice(idx)]
    }
  }
  const mid = Math.ceil(full.length / 2)
  return [full.slice(0, mid), full.slice(mid)]
}

async function captureExportPaperCanvas() {
  const el = exportPaperRef.value
  return html2canvas(el, {
    scale: 2,
    backgroundColor: '#ffffff',
    useCORS: true,
    scrollX: 0,
    scrollY: 0,
    width: el.offsetWidth,
    height: el.scrollHeight,
    windowWidth: Math.max(document.documentElement.clientWidth, el.offsetWidth + 80),
    windowHeight: Math.max(document.documentElement.clientHeight, el.scrollHeight + 80)
  })
}

async function exportRedHeaderImage() {
  if (!exportPaperRef.value || !exportDlg.doc) return
  exporting.value = true
  try {
    const canvas = await captureExportPaperCanvas()
    const a = document.createElement('a')
    a.href = canvas.toDataURL('image/png')
    a.download = `${exportDlg.doc.docNo || '公文'}_${exportDlg.doc.title || '红头文件'}.png`
    a.click()
    ElMessage.success('高清红头图片已开始下载')
  } catch (e) {
    ElMessage.error('图片生成失败，请重试')
  } finally {
    exporting.value = false
  }
}

async function exportRedHeaderPdf() {
  if (!exportPaperRef.value || !exportDlg.doc) return
  exporting.value = true
  try {
    const canvas = await captureExportPaperCanvas()
    const imgData = canvas.toDataURL('image/jpeg', 0.95)
    const pdf = new jsPDF('p', 'mm', 'a4')
    const pageW = 210
    const pageH = 297
    const imgW = pageW
    const imgH = (canvas.height * imgW) / canvas.width
    let heightLeft = imgH
    let position = 0
    pdf.addImage(imgData, 'JPEG', 0, position, imgW, imgH)
    heightLeft -= pageH
    while (heightLeft > 2) {
      position -= pageH
      pdf.addPage()
      pdf.addImage(imgData, 'JPEG', 0, position, imgW, imgH)
      heightLeft -= pageH
    }
    pdf.save(`${exportDlg.doc.docNo || '公文'}_${exportDlg.doc.title || '红头文件'}.pdf`)
    ElMessage.success('正式红头 PDF 已导出')
  } catch (e) {
    ElMessage.error('PDF 导出失败，请重试')
  } finally {
    exporting.value = false
  }
}

// ---- 详情抽屉与附件预览 ----
const viewer = reactive({ visible: false, row: null, files: [] })
const filePreview = reactive({ visible: false, file: null })

async function openView(row) {
  viewer.row = row
  viewer.files = []
  viewer.visible = true
  try { viewer.files = (await fileApi.list('oa_document', row.id)) || [] } catch {}
}
function previewFile(f) {
  filePreview.file = f
  filePreview.visible = true
}
async function downloadFile(f) {
  await startFileDownload(f.id, f.originalName)
}

// ---- 模板管理 ----
const tplDlg = reactive({ visible: false, filterCat: 'TENANT_OUT' })
const tplEditDlg = reactive({ visible: false, saving: false })
const tplEditForm = reactive({ id: null, category: 'TENANT_OUT', name: '', titleTemplate: '', defaultRecipient: '', contentTemplate: '', sort: 50 })
const filteredTemplates = computed(() => (templates.value || []).filter((t) => t.category === tplDlg.filterCat))

function openTemplateManager() {
  tplDlg.visible = true
}
function openTplEdit(row = null) {
  if (row) Object.assign(tplEditForm, row)
  else Object.assign(tplEditForm, { id: null, category: tplDlg.filterCat, name: '', titleTemplate: '', defaultRecipient: '', contentTemplate: '', sort: 50 })
  tplEditDlg.visible = true
}
async function saveTpl() {
  tplEditDlg.saving = true
  try {
    if (tplEditForm.id) await documentApi.updateTemplate({ ...tplEditForm })
    else await documentApi.addTemplate({ ...tplEditForm })
    ElMessage.success('模板已保存')
    tplEditDlg.visible = false
    templates.value = (await documentApi.listTemplates()) || []
  } finally {
    tplEditDlg.saving = false
  }
}
async function deleteTpl(id) {
  await documentApi.removeTemplate(id)
  ElMessage.success('模板已删除')
  templates.value = (await documentApi.listTemplates()) || []
}

// ---- 红头与文号配置 ----
const cfgDlg = reactive({ visible: false, saving: false })
const cfgForm = reactive({ redHeaderOrg: '', signOrg: '', prefixTenantOut: '', prefixInternal: '', prefixTenantIn: '', prefixGovIn: '' })

function openConfigDialog() {
  Object.assign(cfgForm, docConfig.value)
  cfgDlg.visible = true
}
async function saveConfig() {
  cfgDlg.saving = true
  try {
    docConfig.value = await documentApi.saveConfig({ ...cfgForm })
    ElMessage.success('红头与文号规则已更新')
    cfgDlg.visible = false
    await refreshOfflineNextNo()
  } finally {
    cfgDlg.saving = false
  }
}

function formatChineseDate(d) {
  const str = d || parkToday()
  const parts = String(str).split('-')
  if (parts.length === 3) {
    return `${parts[0]}年${Number(parts[1])}月${Number(parts[2])}日`
  }
  return str
}

onMounted(async () => {
  await Promise.all([loadMeta(), load(), loadStats(), refreshOfflineNextNo()])
})
</script>

<style scoped>
.doc-page { display: flex; flex-direction: column; gap: 12px; }
.doc-top-bar {
  display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px;
  background: rgba(255, 255, 255, 0.92); border: 1px solid #e6e9f2; border-radius: 12px; padding: 10px 14px;
}
.cat-tabs { display: flex; gap: 6px; flex-wrap: wrap; }
.cat-tab-btn {
  display: inline-flex; align-items: center; gap: 6px;
  border: 1px solid #e2e8f0; background: #fff; color: #334155;
  padding: 6px 14px; border-radius: 999px; font-size: 13px; font-weight: 600; cursor: pointer;
  transition: all 0.15s;
}
.cat-tab-btn:hover { border-color: #6366f1; color: #4f46e5; }
.cat-tab-btn.active { background: #4f46e5; border-color: #4f46e5; color: #fff; box-shadow: 0 4px 12px rgba(79, 70, 229, 0.25); }
.cat-cnt { font-size: 11.5px; opacity: 0.85; background: rgba(15, 23, 42, 0.08); padding: 0 7px; border-radius: 999px; }
.cat-tab-btn.active .cat-cnt { background: rgba(255, 255, 255, 0.22); }
.top-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }

.offline-drop-panel {
  display: grid; grid-template-columns: minmax(0, 1.35fr) minmax(260px, 1fr); gap: 14px;
  background: rgba(255, 255, 255, 0.92); border: 1px solid #e2e8f0; border-radius: 12px; padding: 12px 16px;
  transition: all 0.16s;
}
.offline-drop-panel.is-drag-over { border: 2px dashed #4f46e5; background: #eef2ff; }
@media (max-width: 960px) { .offline-drop-panel { grid-template-columns: 1fr; } }
.od-left { display: flex; flex-direction: column; gap: 8px; }
.od-title { display: flex; align-items: center; gap: 8px; font-size: 14px; color: #0f172a; }
.od-controls { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.od-lb { font-size: 12.5px; color: #64748b; }
.next-no-chip { font-size: 12px; color: #4f46e5; background: #eef2ff; padding: 3px 9px; border-radius: 6px; }
.od-extra-inputs { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.od-drop-box {
  border: 2px dashed #a5b4fc; border-radius: 10px; background: #f8fafc;
  display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6px;
  padding: 14px 16px; text-align: center; cursor: pointer; transition: all 0.15s;
}
.od-drop-box:hover { border-color: #4f46e5; background: #eef2ff; }
.od-drop-icon { font-size: 24px; line-height: 1; }
.od-drop-text { font-size: 12.5px; color: #475569; line-height: 1.5; }
.od-drop-text em { color: #4f46e5; font-style: normal; font-weight: 600; }

.doc-no-txt { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-weight: 600; color: #1e293b; font-size: 12.5px; }
.title-cell { display: flex; align-items: center; gap: 6px; }
.mode-mini { flex-shrink: 0; }
.title-txt { font-weight: 600; color: #0f172a; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sub-line { font-size: 11px; color: #94a3b8; }
.muted { color: #94a3b8; }
.pager { margin-top: 14px; justify-content: flex-end; }

.draft-layout.has-preview { display: grid; grid-template-columns: minmax(0, 1.05fr) minmax(0, 0.95fr); gap: 18px; align-items: start; }
@media (max-width: 1024px) { .draft-layout.has-preview { grid-template-columns: 1fr; } }
.tpl-pick-row { display: flex; gap: 8px; width: 100%; }

.live-preview-pane { background: #f1f5f9; border: 1px solid #e2e8f0; border-radius: 12px; padding: 10px 12px; }
.lp-bar { display: flex; justify-content: space-between; align-items: center; font-size: 12px; font-weight: 600; color: #334155; margin-bottom: 8px; }
.lp-tip { font-weight: 400; color: #64748b; }
.red-paper-scroll { max-height: 620px; overflow: auto; display: flex; justify-content: center; padding: 6px; }

/* 国标红头公文纸样式（在线起草实时预览与正式导出采用完全一致的均衡排版） */
.red-paper {
  width: 100%;
  background: #ffffff;
  color: #111827;
  padding: 40px 44px 56px;
  border-radius: 4px;
  box-shadow: 0 6px 20px rgba(15, 23, 42, 0.1);
  font-family: "FangSong", "STFangsong", "SimSun", "Songti SC", serif;
  box-sizing: border-box;
  overflow: visible;
}
.export-paper-stage {
  background: #e2e8f0;
  padding: 20px 18px 28px;
  border-radius: 10px;
  max-height: 70vh;
  overflow: auto;
  display: flex;
  justify-content: center;
  align-items: flex-start;
}
.export-paper {
  width: 680px;
  min-height: 960px;
  padding: 54px 62px 84px;
  box-sizing: border-box;
  flex-shrink: 0;
}
.rp-header {
  text-align: center;
  color: #cc0000;
  font-family: "SimSun", "STSong", "Songti SC", serif;
  font-size: 26px;
  font-weight: 700;
  letter-spacing: 2px;
  line-height: 1.4;
}
.export-paper .rp-header {
  font-size: 28px;
  letter-spacing: 2.5px;
  line-height: 1.42;
}
.rp-doc-no {
  text-align: center;
  margin-top: 14px;
  font-size: 14px;
  color: #374151;
  letter-spacing: 0.5px;
}
.rp-red-line {
  margin: 12px 0 24px;
  height: 5px;
  border-top: 2.5px solid #cc0000;
  border-bottom: 1px solid #cc0000;
}
.rp-title {
  margin: 0 0 22px;
  text-align: center;
  font-family: "SimHei", "STHeiti", "PingFang SC", sans-serif;
  font-size: 20px;
  font-weight: 700;
  line-height: 1.45;
  color: #111827;
}
.export-paper .rp-title { font-size: 22px; margin-bottom: 26px; }
.rp-body {
  white-space: pre-wrap;
  font-size: 15px;
  line-height: 2;
  color: #1f2937;
  min-height: 200px;
  word-break: break-word;
}
.export-paper .rp-body { font-size: 16.5px; line-height: 2.02; min-height: 360px; }
.rp-sign-wrap {
  margin-top: 36px;
  padding-bottom: 12px;
  display: flex;
  justify-content: flex-end;
}
.rp-sign-box {
  position: relative;
  text-align: center;
  min-width: 260px;
  min-height: 148px;
  padding: 46px 22px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
}
.rp-sign-org {
  position: relative;
  z-index: 2;
  font-size: 15.5px;
  font-weight: 600;
  color: #111827;
  white-space: nowrap;
}
.rp-sign-date {
  position: relative;
  z-index: 2;
  margin-top: 8px;
  font-size: 14.5px;
  color: #374151;
}
.rp-seal-img {
  position: absolute;
  left: 50%;
  top: 50%;
  margin-left: -66px;
  margin-top: -66px;
  width: 132px;
  height: 132px;
  object-fit: contain;
  opacity: 0.88;
  z-index: 3;
  pointer-events: none;
}

.export-toolbar {
  display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 10px;
  margin-bottom: 12px;
}
.et-left, .et-right { display: flex; align-items: center; gap: 8px; }
.et-lb { font-size: 13px; color: #475569; }

.content-block { margin-top: 16px; }
.content-label { color: #64748b; font-size: 13px; font-weight: 600; margin-bottom: 8px; }
.content-body { white-space: pre-wrap; line-height: 1.75; color: #1e293b; background: #f8fafc; padding: 12px 14px; border-radius: 8px; border: 1px solid #e2e8f0; }
.viewer-file-list { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 8px; }
.vf-item { display: flex; align-items: center; gap: 8px; padding: 8px 10px; background: #f8fafc; border-radius: 8px; border: 1px solid #e2e8f0; }
.vf-name { flex: 1; font-size: 13px; color: #0f172a; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.tpl-mgr-top { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }

@media (max-width: 767px) {
  .draft-layout { grid-template-columns: 1fr !important; }
  .export-toolbar { flex-direction: column; align-items: stretch; }
  .et-left, .et-right { width: 100%; flex-wrap: wrap; }
  .et-right .el-button { flex: 1 1 auto; margin-left: 0; }
  .export-paper-stage { justify-content: flex-start !important; -webkit-overflow-scrolling: touch; }
}
</style>
