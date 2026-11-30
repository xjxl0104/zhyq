<template>
  <div class="page-container">
    <!-- 顶部合并视图切换：默认显示物业报修，可一键切换工单汇总 -->
    <div class="wo-view-bar">
      <el-radio-group v-model="activeView" size="default" class="wo-view-switch">
        <el-radio-button value="list">物业报修</el-radio-button>
        <el-radio-button value="summary">工单汇总</el-radio-button>
      </el-radio-group>
    </div>

    <WorkOrderSummary v-if="activeView === 'summary'" embedded @filter-status="onSummaryFilterStatus" />

    <template v-else>
    <!-- 统计卡片 -->
    <div class="stat-row">
      <div class="stat-card">
        <!-- 取 pendingDispatch 而非 pending:后端已把 pending 改为"在办合计"口径 -->
        <div class="stat-label">待派单</div>
        <div class="stat-value warning">{{ stats.pendingDispatch || 0 }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">处理中</div>
        <div class="stat-value primary">{{ stats.processing || 0 }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">已完成</div>
        <div class="stat-value success">{{ stats.done || 0 }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">总工单</div>
        <div class="stat-value">{{ stats.total || 0 }}</div>
      </div>
    </div>

    <!-- 查询区 -->
    <details class="search-bar" :open="!isMobile">
      <summary class="search-bar__summary">查询与筛选</summary>
      <el-form :inline="true" :model="query">
        <el-form-item label="工单号">
          <el-input v-model="query.code" placeholder="请输入工单号" clearable style="width: 180px" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="query.orderType" placeholder="全部" clearable style="width: 120px">
            <el-option v-for="t in orderTypes" :key="t" :label="t" :value="t" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 130px">
            <el-option v-for="(v, k) in statusMap" :key="k" :label="v.label" :value="Number(k)" />
          </el-select>
        </el-form-item>
        <el-form-item label="紧急度">
          <el-select v-model="query.urgency" placeholder="全部" clearable style="width: 110px">
            <el-option v-for="(v, k) in urgencyMap" :key="k" :label="v.label" :value="Number(k)" />
          </el-select>
        </el-form-item>
        <el-form-item label="楼宇">
          <el-select v-model="query.buildingId" placeholder="全部楼宇" clearable filterable style="width: 170px" @change="changeFilterBuilding">
            <el-option v-for="b in filterBuildings" :key="b.id" :label="b.name" :value="b.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="楼层">
          <el-select v-model="query.floorId" placeholder="全部楼层" clearable :disabled="!query.buildingId" style="width: 120px" @change="changeFilterFloor">
            <el-option v-for="f in filterFloors" :key="f.id" :label="f.name" :value="f.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="分区">
          <el-select v-model="query.zone" placeholder="整层 / 所有分区" clearable :disabled="!query.floorId" style="width: 145px">
            <el-option v-for="z in ['A', 'B', 'C']" :key="z" :label="`${z}区`" :value="z" />
          </el-select>
        </el-form-item>
        <el-form-item label="租客">
          <el-select v-model="query.tenantName" placeholder="全部租客 / 输入名称" clearable filterable allow-create default-first-option style="width: 180px">
            <el-option v-for="name in tenantFilterNames" :key="name" :label="name" :value="name" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search"><el-icon><Search /></el-icon>查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </details>

    <!-- 表格区 -->
    <div class="table-card">
      <HighlightNotice
        :visible="isHighlighting"
        :highlight-id="highlightId"
        label="工单"
        @clear="clearHighlight"
      />
      <div class="toolbar">
        <el-button type="primary" @click="openDialog()"><el-icon><Plus /></el-icon>新增工单</el-button>
        <el-button @click="openWecom">
          <el-icon><ChatDotRound /></el-icon>企业微信通知
          <el-tag v-if="wecom.enabled" type="success" size="small" style="margin-left: 6px">已开启</el-tag>
        </el-button>
      </div>
      <MobileRecordList
        v-if="isMobile"
        :items="list"
        :loading="loading"
        :row-class-name="rowClass"
        empty-text="暂无工单"
      >
        <template #title="{ row }">
          <span>{{ row.title || row.code }}</span>
          <el-tag :type="statusMap[row.status]?.type || 'info'">
            {{ statusMap[row.status]?.label || row.status }}
          </el-tag>
          <el-tag v-if="isRectificationOverdue(row)" type="danger">整改超时</el-tag>
        </template>
        <template #default="{ row }">
          <div class="mobile-record-summary">
            <el-tag size="small" :type="urgencyMap[row.urgency]?.type || 'info'">
              {{ urgencyMap[row.urgency]?.label || row.urgency }}
            </el-tag>
            <span>{{ row.location || '未填写位置' }}</span>
          </div>
          <div class="mobile-record-meta">{{ row.code }}</div>
          <details class="mobile-record-details">
            <summary :aria-label="`查看工单 ${row.code} 全部信息`">查看全部信息</summary>
            <dl class="mobile-record-fields">
              <div class="mobile-record-field mobile-record-field--wide"><dt>标题</dt><dd>{{ row.title || '-' }}</dd></div>
              <div class="mobile-record-field"><dt>工单号</dt><dd>{{ row.code || '-' }}</dd></div>
              <div class="mobile-record-field"><dt>位置</dt><dd>{{ row.location || '-' }}</dd></div>
              <div class="mobile-record-field"><dt>分类</dt><dd>{{ row.category || '-' }}</dd></div>
              <div class="mobile-record-field"><dt>紧急度</dt><dd>{{ urgencyMap[row.urgency]?.label || row.urgency || '-' }}</dd></div>
              <div class="mobile-record-field"><dt>整改时限</dt><dd>{{ rectificationLabel(row) }}</dd></div>
              <div class="mobile-record-field"><dt>整改截止</dt><dd>{{ formatRectificationDeadline(row) }}</dd></div>
              <div class="mobile-record-field"><dt>状态</dt><dd>{{ statusMap[row.status]?.label || row.status || '-' }}</dd></div>
              <div class="mobile-record-field"><dt>处理人</dt><dd>{{ row.assignee || '-' }}</dd></div>
              <div class="mobile-record-field mobile-record-field--wide"><dt>创建时间</dt><dd>{{ row.createTime || '-' }}</dd></div>
            </dl>
          </details>
        </template>
        <template #actions="{ row }">
          <el-button v-if="[1,2,3].includes(row.status)" :aria-label="`修改工单 ${row.code}`" link type="primary" @click="openEdit(row)">修改</el-button>
          <el-button v-if="row.status === 1" :aria-label="`派发工单 ${row.code}`" link type="primary" @click="openDispatch(row)">派单</el-button>
          <el-button v-if="row.status === 2" :aria-label="`接收工单 ${row.code}`" link type="primary" @click="doAccept(row)">接单</el-button>
          <el-button v-if="row.status === 3" :aria-label="`登记工单 ${row.code} 到场`" link type="warning" @click="doArrive(row)">到场</el-button>
          <el-button v-if="row.status === 3" :aria-label="`完成工单 ${row.code}`" link type="primary" @click="doFinish(row)">完成</el-button>
          <el-button v-if="row.status === 4" :aria-label="`验收工单 ${row.code}`" link type="success" @click="openVerify(row)">验收</el-button>
          <el-button v-if="row.status !== 6" :aria-label="`关闭工单 ${row.code}`" link type="danger" @click="doClose(row)">关闭</el-button>
          <el-button :aria-label="`查看工单 ${row.code} 详情`" link type="info" @click="openDetail(row)">详情</el-button>
        </template>
      </MobileRecordList>
      <el-table v-else :data="list" v-loading="loading" border stripe :row-class-name="rowClass">
        <el-table-column type="index" label="序号" width="70" />
        <el-table-column prop="code" label="工单号" min-width="150" />
        <el-table-column prop="title" label="标题" min-width="140" show-overflow-tooltip />
        <el-table-column prop="location" label="位置" min-width="120" show-overflow-tooltip />
        <el-table-column prop="category" label="分类" width="100" />
        <el-table-column label="紧急度" width="90">
          <template #default="{ row }">
            <el-tag :type="urgencyMap[row.urgency]?.type || 'info'">
              {{ urgencyMap[row.urgency]?.label || row.urgency }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusMap[row.status]?.type || 'info'">
              {{ statusMap[row.status]?.label || row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="整改截止" min-width="175">
          <template #default="{ row }">
            <span>{{ formatRectificationDeadline(row) }}</span>
            <el-tag v-if="isRectificationOverdue(row)" type="danger" size="small" style="margin-left: 6px">超时</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="assignee" label="处理人" width="100" />
        <el-table-column prop="createTime" label="创建时间" width="170" />
        <el-table-column label="操作" width="260" fixed="right">
          <template #default="{ row }">
            <el-button v-if="[1,2,3].includes(row.status)" link type="primary" @click="openEdit(row)">修改</el-button>
            <el-button v-if="row.status === 1" link type="primary" @click="openDispatch(row)">派单</el-button>
            <el-button v-if="row.status === 2" link type="primary" @click="doAccept(row)">接单</el-button>
            <el-button v-if="row.status === 3" link type="warning" @click="doArrive(row)">到场</el-button>
            <el-button v-if="row.status === 3" link type="primary" @click="doFinish(row)">完成</el-button>
            <el-button v-if="row.status === 4" link type="success" @click="openVerify(row)">验收</el-button>
            <el-button v-if="row.status !== 6" link type="danger" @click="doClose(row)">关闭</el-button>
            <el-button link type="info" @click="openDetail(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination class="pager" background layout="total, prev, pager, next, sizes"
                     :total="total" v-model:current-page="query.pageNo"
                     v-model:page-size="query.pageSize" :page-sizes="[10,20,50]" @change="load" />
    </div>

    <!-- 新增工单弹窗 -->
    <el-dialog v-model="dialog.visible" :title="dialog.title" width="min(820px, 94vw)" destroy-on-close :close-on-click-modal="false">
      <el-alert
        v-if="routineDraft.itemId"
        type="info"
        show-icon
        :closable="false"
        style="margin-bottom: 14px"
        :title="`已自动带入「${routineDraft.moduleLabel || '巡检'}」异常信息，请完善楼层定位、供应商、紧急度或整改时限后点击确定创建工单，保存后将自动关联回该巡检记录。`"
      />
      <el-form :model="form" label-width="112px" ref="formRef" :rules="rules">
        <el-form-item label="标题" prop="title"><el-input v-model="form.title" /></el-form-item>
        <el-form-item label="类型">
          <el-select v-model="form.orderType" style="width: 100%">
            <el-option v-for="t in orderTypes" :key="t" :label="t" :value="t" />
          </el-select>
        </el-form-item>
        <el-form-item label="楼层定位">
          <WorkOrderLocation v-if="dialog.visible" :key="locationKey" :model-value="floorLocation" :project-id="form.projectId" @update:model-value="setFloorLocation" @busy="locationBusy = $event" />
        </el-form-item>
        <el-form-item label="备注说明"><el-input v-model="form.location" placeholder="可补充维修位置等说明，如东侧电梯口、消防通道" /></el-form-item>
        <el-form-item label="分类"><el-input v-model="form.category" placeholder="如:水电/空调/门窗" /></el-form-item>
        <el-form-item label="紧急度">
          <el-radio-group v-model="form.urgency">
            <el-radio :value="1">低</el-radio>
            <el-radio :value="2">中</el-radio>
            <el-radio :value="3">高</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="整改时限" prop="slaResolveMin">
          <el-select v-model="form.slaResolveMin" placeholder="请选择整改时限" style="width: 100%">
            <el-option v-for="option in rectificationOptions" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="供应商">
          <el-select
            v-model="form.supplierId"
            filterable
            clearable
            placeholder="选择承接该工单的单位(可不填)"
            style="width: 100%"
            @change="onUnitChange"
          >
            <el-option
              v-for="u in selectableUnits"
              :key="u.id"
              :label="u.serviceScope ? `${u.name}（${u.serviceScope}）` : u.name"
              :value="u.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="供应商联系人">
          <el-input v-model="form.contact" placeholder="选供应商后自动带出，可改" />
        </el-form-item>
        <el-form-item label="供应商电话">
          <el-input v-model="form.contactPhone" placeholder="选供应商后自动带出，可改" />
        </el-form-item>
        <el-form-item label="报修租客">
          <el-select v-model="form.tenantContactRefId" clearable filterable placeholder="选择租客公司（可不填）" style="width: 100%" @change="onTenantChange">
            <el-option v-for="t in tenantOptions" :key="t.id" :label="t.name" :value="t.id" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="form.tenantContactRefId || form.tenantRefId" label="租客联系人">
          <el-input v-model="form.tenantContact" placeholder="选联系人后自动带出" :readonly="!!form.tenantContactRefId" />
        </el-form-item>
        <el-form-item v-if="form.tenantContactRefId || form.tenantRefId" label="租客电话">
          <el-input v-model="form.tenantContactPhone" placeholder="选联系人后自动带出" :readonly="!!form.tenantContactRefId" />
        </el-form-item>
        <el-form-item label="其他备注"><el-input v-model="form.remark" type="textarea" :rows="3" /></el-form-item>
        <el-form-item v-if="routineDraft.itemId && routineDraft.photos.length" label="巡检现场照片">
          <div class="routine-draft-photos">
            <el-tag
              v-for="(p, idx) in routineDraft.photos"
              :key="p.id"
              closable
              type="success"
              effect="plain"
              @close="routineDraft.photos.splice(idx, 1)"
            >
              {{ p.originalName || `现场水印照_${p.id}.jpg` }}
            </el-tag>
            <div class="routine-draft-tip">提交工单后将自动复制到本工单附件中，也可在下方继续补充拍照。</div>
          </div>
        </el-form-item>
        <el-form-item label="附件"><FileUpload :key="locationKey" v-model="attachFiles" biz-type="work_order" :biz-id="form.id" camera @busy="attachmentBusy = $event" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="attachmentBusy || locationBusy" @click="submit">确定</el-button>
      </template>
    </el-dialog>

    <!-- 企业微信群通知设置 -->
    <el-dialog v-model="wecom.visible" title="企业微信群通知" width="620px">
      <el-alert type="info" :closable="false" show-icon style="margin-bottom: 14px"
                title="填入企业微信群机器人的 Webhook 地址后，每新建一条工单会自动往该群发一条报修信息。留空并保存即关闭推送。" />
      <el-form label-width="110px">
        <el-form-item label="Webhook 地址">
          <el-input v-model="wecom.webhook" type="textarea" :rows="3"
                    placeholder="https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=..." />
        </el-form-item>
        <el-form-item label="怎么获取">
          <div class="wecom-tip">
            企业微信电脑端 → 进入群聊 → 右上角「...」→ 群机器人 → 添加机器人 → 复制 Webhook 地址
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="wecom.visible = false">取消</el-button>
        <el-button :loading="wecom.testing" :disabled="!wecom.enabled" @click="testWecom">发送测试消息</el-button>
        <el-button type="primary" :loading="wecom.saving" @click="saveWecom">保存</el-button>
      </template>
    </el-dialog>

    <!-- 派单弹窗 -->
    <el-dialog v-model="dispatchDialog.visible" title="派单" width="420px">
      <el-form :model="dispatchForm" label-width="90px" ref="dispatchFormRef" :rules="dispatchRules">
        <el-form-item label="工单号">
          <el-input :model-value="dispatchDialog.row?.code" disabled />
        </el-form-item>
        <el-form-item label="责任人" prop="assignee">
          <el-select v-model="dispatchForm.assignee" filterable placeholder="请选择责任人" style="width: 100%">
            <el-option v-for="u in staffList" :key="u.id" :label="u.nickname || u.username" :value="u.username" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dispatchDialog.visible = false">取消</el-button>
        <el-button type="primary" @click="submitDispatch">确认派单</el-button>
      </template>
    </el-dialog>

    <!-- 处理照片与流转在服务端一次提交，上传未完成时禁止流转。 -->
    <el-dialog v-model="finishDialog.visible" title="处理完成" width="640px" destroy-on-close
               :close-on-click-modal="false" :close-on-press-escape="!finishBusy && !finishSaving"
               :show-close="!finishBusy && !finishSaving">
      <el-form label-width="100px">
        <el-form-item label="工单号"><el-input :model-value="finishDialog.row?.code" disabled /></el-form-item>
        <el-form-item label="处理结果">
          <el-input v-model="finishForm.content" type="textarea" :rows="3" :disabled="finishSaving" placeholder="请填写维修处理情况" />
        </el-form-item>
        <el-form-item label="处理现场照片" required>
          <div>
            <p class="completion-photo-tip">请至少拍照或上传一张处理现场照片，上传成功后才能提交验收。</p>
            <FileUpload v-if="finishDialog.visible" :key="finishDialog.row?.id" v-model="finishForm.files"
                        biz-type="work_order_finish" camera photos-only :disabled="finishSaving" @busy="finishBusy = $event" />
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="finishBusy || finishSaving" @click="finishDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="finishSaving" :disabled="finishBusy || !finishForm.files.length" @click="submitFinish">提交验收</el-button>
      </template>
    </el-dialog>

    <!-- 验收弹窗 -->
    <el-dialog v-model="verifyDialog.visible" title="验收" width="min(640px, 94vw)" destroy-on-close :close-on-click-modal="false">
      <el-form :model="verifyForm" label-width="90px">
        <el-form-item label="工单号">
          <el-input :model-value="verifyDialog.row?.code" disabled />
        </el-form-item>
        <el-form-item label="满意度">
          <el-rate v-model="verifyForm.score" :max="5" show-score />
        </el-form-item>
        <el-form-item label="验收照片">
          <FileUpload v-if="verifyDialog.visible" :key="verifyDialog.row?.id" v-model="verifyForm.files"
                      biz-type="work_order_verify" camera photos-only :disabled="verifySaving" @busy="verifyBusy = $event" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="verifyBusy || verifySaving" @click="verifyDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="verifySaving" :disabled="verifyBusy" @click="submitVerify">确认验收</el-button>
      </template>
    </el-dialog>

    <!-- 详情弹窗(流转时间线) -->
    <el-dialog v-model="detailDialog.visible" title="工单详情" width="min(720px, 94vw)" destroy-on-close>
      <el-descriptions :column="isMobile ? 1 : 2" border size="small" style="margin-bottom: 16px">
        <el-descriptions-item label="工单号">{{ detail.order?.code }}</el-descriptions-item>
        <el-descriptions-item label="标题">{{ detail.order?.title }}</el-descriptions-item>
        <el-descriptions-item label="位置">{{ detail.order?.location || '-' }}</el-descriptions-item>
        <el-descriptions-item label="分类">{{ detail.order?.category || '-' }}</el-descriptions-item>
        <el-descriptions-item label="处理人">{{ detail.order?.assignee || '-' }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="statusMap[detail.order?.status]?.type || 'info'">
            {{ statusMap[detail.order?.status]?.label || detail.order?.status }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="到场时间">{{ detail.order?.arriveTime || '-' }}</el-descriptions-item>
        <el-descriptions-item label="完成时间">{{ detail.order?.finishTime || '-' }}</el-descriptions-item>
        <el-descriptions-item label="整改时限">{{ rectificationLabel(detail.order) }}</el-descriptions-item>
        <el-descriptions-item label="整改截止">
          {{ formatRectificationDeadline(detail.order) }}
          <el-tag v-if="isRectificationOverdue(detail.order)" type="danger" size="small" style="margin-left: 6px">超时</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="供应商">{{ unitName(detail.order?.supplierId) }}</el-descriptions-item>
        <el-descriptions-item label="报修租客">{{ tenantName(detail.order) }}</el-descriptions-item>
        <el-descriptions-item label="租客联系人">{{ detail.order?.tenantContact || '-' }}</el-descriptions-item>
        <el-descriptions-item label="租客电话">{{ detail.order?.tenantContactPhone || '-' }}</el-descriptions-item>
        <el-descriptions-item label="来源">
          <span>{{ detail.order?.source || '手工新建' }}</span>
          <!-- sourceType+sourceId 打通后才能反查源记录;存量数据只有类型没有 id -->
          <el-button
            v-if="sourceLink(detail.order)"
            link
            type="primary"
            style="margin-left: 8px"
            @click="gotoSource(detail.order)"
          >查看来源记录</el-button>
        </el-descriptions-item>
      </el-descriptions>

      <el-button v-if="detail.order && canLocateOrder(detail.order)" type="primary" plain @click="router.push({ path: '/dashboard', query: { floor: String(spatialWorkOrder(detail.order).floor), workOrderId: String(detail.order.id) } })">在 3D 中定位</el-button>
      <p v-if="detail.floor">楼层：{{ detail.building?.name }} / {{ detail.floor.name }}{{ detail.order?.zone ? ` / ${detail.order.zone}区` : '' }}</p>
      <FloorPlanViewer v-if="detail.order?.floorPlanFileId" :file-id="detail.order.floorPlanFileId" :point="{ x: Number(detail.order.planX), y: Number(detail.order.planY) }" />
      <div v-if="detailFiles.length" class="detail-files">
        <div class="detail-files-hd">报修照片 / 附件</div>
        <WorkOrderPhotoGallery :files="detailFiles" />
      </div>
      <el-divider content-position="left">流转记录</el-divider>
      <el-timeline v-if="detail.logs?.length">
        <el-timeline-item v-for="log in detail.logs" :key="log.id"
                          :timestamp="log.createTime" placement="top">
          <span style="font-weight: 600">{{ log.action }}</span>
          <span v-if="log.operator" style="color: var(--text-secondary)"> · {{ log.operator }}</span>
          <div style="color: #606266; margin-top: 4px">{{ log.content }}</div>
          <div v-if="log.action === '处理' && detailCompletionFiles.length" class="completion-photos">
            <div class="detail-files-hd">处理现场照片（{{ detailCompletionFiles.length }}张）</div>
            <WorkOrderPhotoGallery :files="detailCompletionFiles" />
          </div>
          <div v-if="log.action === '验收' && detailVerifyFiles.length" class="completion-photos">
            <div class="detail-files-hd">验收现场照片（{{ detailVerifyFiles.length }}张）</div>
            <WorkOrderPhotoGallery :files="detailVerifyFiles" />
          </div>
        </el-timeline-item>
      </el-timeline>
      <el-empty v-else description="暂无流转记录" :image-size="80" />
    </el-dialog>
    </template>
  </div>
</template>

<script setup>
import { canLocateOrder, spatialWorkOrder } from '@/views/twin/workOrderSpatial'
import { computed, reactive, ref, watch, onMounted, onUnmounted } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ChatDotRound } from '@element-plus/icons-vue'
import { workOrderApi } from '@/api/property'
import request from '@/utils/request'
import { supplierApi } from '@/api/supplier'
import { buildingApi, floorApi } from '@/api/building'
import { fileApi } from '@/api/file'
import FileUpload from '@/components/FileUpload.vue'
import WorkOrderLocation from '@/components/WorkOrderLocation.vue'
import FloorPlanViewer from '@/components/FloorPlanViewer.vue'
import WorkOrderPhotoGallery from '@/components/WorkOrderPhotoGallery.vue'
import HighlightNotice from '@/components/HighlightNotice.vue'
import MobileRecordList from '@/components/MobileRecordList.vue'
import WorkOrderSummary from './WorkOrderSummary.vue'
import { SOURCE_ROUTES, useHighlightFilter } from '@/composables/useSourceLink'
import { useResponsive } from '@/composables/useResponsive'
import { rectificationOptions, rectificationOverdue, formatRectificationDeadline } from '@/utils/workOrderDeadline'

const router = useRouter()
const route = useRoute()
const { isMobile } = useResponsive()

const activeView = ref(route.query?.view === 'summary' ? 'summary' : 'list')
watch(() => route.query?.view, (v) => {
  if (v === 'summary') activeView.value = 'summary'
  else if (v === 'list') activeView.value = 'list'
})
function onSummaryFilterStatus(status) {
  query.status = status
  query.pageNo = 1
  activeView.value = 'list'
  load()
}

const orderTypes = ['报修', '巡检', '告警', '其他']
const urgencyMap = {
  1: { label: '低', type: 'info' },
  2: { label: '中', type: 'warning' },
  3: { label: '高', type: 'danger' }
}
const statusMap = {
  1: { label: '待派单', type: 'warning' },
  2: { label: '待接单', type: 'warning' },
  3: { label: '处理中', type: 'primary' },
  4: { label: '待验收', type: 'primary' },
  5: { label: '已完成', type: 'success' },
  6: { label: '已关闭', type: 'info' },
  7: { label: '已超时', type: 'danger' }
}
const clock = ref(Date.now())
const isRectificationOverdue = order => rectificationOverdue(order, new Date(clock.value))
const rectificationLabel = order => {
  const minutes = Number(order?.slaResolveMin)
  if (!minutes) return '未设置'
  return minutes % 1440 === 0 ? `${minutes / 1440}天` : `${minutes}分钟`
}
let clockTimer
const filterBuildings = ref([])
const filterFloors = ref([])
const tenantOptions = ref([])
const legacyTenants = ref([])
const tenantFilterNames = computed(() => [...new Set([...tenantOptions.value, ...legacyTenants.value].map(t => t.name).filter(Boolean))])
const tenantName = order => order?.tenantName ||
  (order?.tenantRefId ? legacyTenants.value.find(t => t.id === order.tenantRefId)?.name || `租客 #${order.tenantRefId}` : '-')
async function changeFilterBuilding(id) {
  query.floorId = null
  query.zone = null
  filterFloors.value = []
  if (id) filterFloors.value = await floorApi.list(id)
}
function changeFilterFloor() { query.zone = null }

const loading = ref(false)
const list = ref([])
const total = ref(0)
const stats = reactive({ pending: 0, processing: 0, done: 0, total: 0 })
const query = reactive({ pageNo: 1, pageSize: 10, code: '', orderType: null, status: null, urgency: null,
  buildingId: null, floorId: null, zone: null, tenantName: null, id: null })

async function load() {
  loading.value = true
  try {
    const res = await workOrderApi.page(query)
    list.value = res.records
    total.value = res.total
  } finally {
    loading.value = false
  }
}

// 反向定位:从源记录的「关联工单」抽屉点进来时筛出那一条。
// immediate:false — 本页 onMounted 已有 refresh(),避免请求两次
const { highlightId, isHighlighting, clearHighlight, rowClass, applyHighlight, search } =
  useHighlightFilter(query, load, { immediate: false })
async function loadStats() {
  Object.assign(stats, await workOrderApi.stats())
}
async function refresh() {
  await Promise.all([load(), loadStats()])
}
function reset() {
  // id 一并清掉,否则从源记录跳来后点重置会仍被定位条件锁住
  Object.assign(query, { pageNo: 1, code: '', orderType: null, status: null, urgency: null,
    buildingId: null, floorId: null, zone: null, tenantName: null, id: null })
  filterFloors.value = []
  highlightId.value = null
  load()
}

// 新增工单
const formRef = ref()
const dialog = reactive({ visible: false, title: '' })
const defaultForm = () => ({ id: null, title: '', orderType: '报修', location: '', category: '', urgency: 2,
  slaResolveMin: 7 * 24 * 60, contact: '', contactPhone: '', tenantName: '', tenantContact: '', tenantContactPhone: '',
  tenantContactRefId: null, remark: '', supplierId: null, tenantRefId: null })
function onTenantChange(id) {
  const tenant = tenantOptions.value.find(t => t.id === id)
  form.tenantRefId = null
  form.tenantName = tenant?.name || ''
  form.tenantContact = tenant?.contact || ''
  form.tenantContactPhone = tenant?.phone || ''
}
// 责任单位下拉:只取启用中的
const unitOptions = ref([])
const selectableUnits = computed(() => unitOptions.value.filter(u => u.status === 1))
function unitName(id) {
  if (!id) return '-'
  return unitOptions.value.find((u) => u.id === id)?.name || `#${id}`
}

// 来源反查:巡检/巡更/三检/投诉/告警转来的工单可跳回源记录。
// 路由映射与源页面共用 useSourceLink 里那一份,别在这儿另写一套。
function sourceLink(order) {
  return order?.sourceType && order?.sourceId && SOURCE_ROUTES[order.sourceType]
}
function gotoSource(order) {
  const path = SOURCE_ROUTES[order.sourceType]
  if (path) router.push({ path, query: { highlightId: order.sourceId } })
}
// 选中责任单位后把它的联系人/电话带进表单,单位没留联系人就不动手填的内容
function onUnitChange(id) {
  const unit = unitOptions.value.find((u) => u.id === id)
  if (!unit) return
  if (unit.contact) form.contact = unit.contact
  if (unit.phone) form.contactPhone = unit.phone
}
async function loadUnitOptions() {
  try {
    unitOptions.value = await supplierApi.options()
  } catch {
    unitOptions.value = []   // 取不到不阻塞建单流程
  }
}
const form = reactive(defaultForm())
const attachFiles = ref([])
const attachmentBusy = ref(false)
const locationBusy = ref(false)
const saving = ref(false)
const locationKey = ref(0)
const floorLocation = ref({ buildingId: null, floorId: null, zone: null, planFileId: null, x: null, y: null })
const locationChanged = ref(false)
function setFloorLocation(value) { floorLocation.value = value; locationChanged.value = true }
function resetLocation(row = {}) {
  locationKey.value++
  locationChanged.value = false
  attachmentBusy.value = false
  locationBusy.value = false
  floorLocation.value = { buildingId: row.buildingId || null, floorId: row.floorId || null, zone: row.zone || null, planFileId: row.floorPlanFileId || null,
    x: row.planX == null ? null : Number(row.planX), y: row.planY == null ? null : Number(row.planY) }
}
const rules = {
  title: [{ required: true, message: '请输入标题', trigger: 'blur' }],
  slaResolveMin: [{ required: true, message: '请选择整改时限', trigger: 'change' }]
}
const routineDraft = reactive({ itemId: null, moduleLabel: '', photos: [] })
function clearRoutineDraft() {
  routineDraft.itemId = null
  routineDraft.moduleLabel = ''
  routineDraft.photos = []
}

function openDialog() {
  clearRoutineDraft()
  dialog.visible = true
  dialog.title = '新增工单'
  Object.keys(form).forEach(key => delete form[key])
  Object.assign(form, defaultForm())
  resetLocation()
  attachFiles.value = []
}

async function openFromRoutineItem(rawItemId) {
  const itemId = Number(rawItemId)
  if (!Number.isFinite(itemId) || itemId <= 0) return
  activeView.value = 'list'
  try {
    const draft = await request.get(`/property/routine/items/${itemId}/workorder-draft`)
    if (draft?.existed && draft?.workOrderId) {
      ElMessage.info(`该巡检异常已关联工单 ${draft.workOrderCode || ''}，已为您定位`)
      const rest = { ...route.query }
      delete rest.createFromRoutineItem
      router.replace({ path: route.path, query: { ...rest, highlightId: String(draft.workOrderId) } })
      return
    }
    openDialog()
    dialog.title = `新增工单（来自${draft?.moduleLabel || '巡检异常'}）`
    form.title = draft?.title || ''
    form.orderType = draft?.orderType || '巡检'
    form.location = draft?.location || ''
    form.category = draft?.category || ''
    form.urgency = draft?.urgency || 2
    form.slaResolveMin = draft?.slaResolveMin || 7 * 24 * 60
    form.source = draft?.source || ''
    form.remark = draft?.remark || ''
    routineDraft.itemId = itemId
    routineDraft.moduleLabel = draft?.moduleLabel || '巡检'
    routineDraft.photos = Array.isArray(draft?.photos) ? draft.photos.map((p) => ({ ...p })) : []
  } catch (e) {
    ElMessage.error(e?.message || '读取巡检异常信息失败')
  }
}

async function openEdit(row) {
  clearRoutineDraft()
  dialog.visible = true
  dialog.title = '修改工单'
  Object.keys(form).forEach(key => delete form[key])
  Object.assign(form, defaultForm(), row)
  if (!rectificationOptions.some(option => option.value === form.slaResolveMin)) form.slaResolveMin = null
  resetLocation(row)
  attachFiles.value = []
  try { const files = await fileApi.list('work_order', row.id); if (form.id === row.id) attachFiles.value = files } catch { /* 页面仍可编辑 */ }
}
async function submit() {
  if (saving.value || attachmentBusy.value || locationBusy.value) return
  await formRef.value.validate()
  saving.value = true
  try {
    const payload = { ...form, ...(form.id && !form.tenantRefId && !form.tenantContactRefId ? { clearTenantRef: true } : {}),
      ...(locationChanged.value ? { floorLocation: floorLocation.value } : {}) }
    if (form.id) await workOrderApi.update(payload)
    else {
      // Keep the new ID if attachment linking fails; retry must not create another order.
      form.id = await workOrderApi.add(payload)
    }
    const pendingIds = attachFiles.value.filter(f => f?.id && !f.bizId).map(f => f.id)
    if (pendingIds.length) {
      await fileApi.attach('work_order', form.id, pendingIds)
      const linked = await fileApi.list('work_order', form.id)
      const linkedById = new Map(linked.map(file => [file.id, file]))
      attachFiles.value = attachFiles.value.map(file => linkedById.get(file.id) || file)
      if (pendingIds.some(id => !linkedById.has(id))) {
        ElMessage.warning('工单已保存，部分照片未关联，请检查附件后重试')
        return
      }
    }
    if (routineDraft.itemId && form.id) {
      try {
        await request.post(`/property/routine/items/${routineDraft.itemId}/bind-workorder`, {
          workOrderId: form.id,
          copyPhotoIds: routineDraft.photos.map((p) => p.id).filter(Boolean)
        })
      } catch {
        ElMessage.warning('工单已创建，但回绑巡检记录失败，请稍后刷新查看')
      }
      clearRoutineDraft()
      if (route.query?.createFromRoutineItem) {
        const rest = { ...route.query }
        delete rest.createFromRoutineItem
        router.replace({ path: route.path, query: rest })
      }
    }
    ElMessage.success('保存成功')
    dialog.visible = false
    refresh()
  } catch {
    ElMessage.error(form.id ? '工单或附件保存未完成，请重试；不会重复建单' : '保存失败，请重试')
  } finally { saving.value = false }
}

// 派单
const dispatchFormRef = ref()
const dispatchDialog = reactive({ visible: false, row: null })
const dispatchForm = reactive({ assignee: '' })
const dispatchRules = { assignee: [{ required: true, message: '请选择责任人', trigger: 'change' }] }
const staffList = ref([])
async function loadStaff() {
  try { staffList.value = await workOrderApi.assignees() || [] } catch (e) { /* 失败时下拉为空,不阻断 */ }
}
function openDispatch(row) {
  dispatchDialog.visible = true
  dispatchDialog.row = row
  dispatchForm.assignee = ''
}
async function submitDispatch() {
  await dispatchFormRef.value.validate()
  await workOrderApi.dispatch(dispatchDialog.row.id, { assignee: dispatchForm.assignee })
  ElMessage.success('派单成功')
  dispatchDialog.visible = false
  refresh()
}

// 接单/到场/完成/关闭
async function doAccept(row) {
  await workOrderApi.accept(row.id)
  ElMessage.success('已接单')
  refresh()
}
async function doArrive(row) {
  await workOrderApi.arrive(row.id)
  ElMessage.success('已登记到场')
  refresh()
}
const finishDialog = reactive({ visible: false, row: null })
const finishForm = ref({ content: '', files: [] })
const finishDrafts = new Map()
const finishBusy = ref(false)
const finishSaving = ref(false)
function doFinish(row) {
  finishDialog.row = row
  if (!finishDrafts.has(row.id)) finishDrafts.set(row.id, reactive({ content: '', files: [] }))
  finishForm.value = finishDrafts.get(row.id)
  finishBusy.value = false
  finishDialog.visible = true
}
async function submitFinish() {
  if (finishBusy.value || finishSaving.value) return
  const photoIds = finishForm.value.files.map(file => file.id).filter(Boolean)
  if (!photoIds.length) { ElMessage.warning('请至少拍照或上传一张处理现场照片'); return }
  finishSaving.value = true
  try {
    await workOrderApi.finish(finishDialog.row.id, { content: finishForm.value.content, photoIds })
    finishDrafts.delete(finishDialog.row.id)
    finishDialog.visible = false
    ElMessage.success('处理照片已保存，工单已提交验收')
    await refresh()
  } catch {
    // 保留文字与已上传照片，允许网络失败后重试。
  } finally { finishSaving.value = false }
}
async function doClose(row) {
  await ElMessageBox.confirm('确认关闭该工单?', '提示', { type: 'warning' }).catch(() => 'cancel')
    .then(async (r) => {
      if (r === 'cancel') return
      await workOrderApi.close(row.id)
      ElMessage.success('工单已关闭')
      refresh()
    })
}

// 验收
const verifyDialog = reactive({ visible: false, row: null })
const verifyForm = reactive({ score: 5, files: [] })
const verifyBusy = ref(false)
const verifySaving = ref(false)
function openVerify(row) {
  verifyDialog.visible = true
  verifyDialog.row = row
  verifyForm.score = 5
  verifyForm.files = []
  verifyBusy.value = false
}
async function submitVerify() {
  if (verifyBusy.value || verifySaving.value) return
  verifySaving.value = true
  try {
    await workOrderApi.verify(verifyDialog.row.id, { score: verifyForm.score,
      photoIds: verifyForm.files.map(file => file.id).filter(Boolean) })
    ElMessage.success('验收完成')
    verifyDialog.visible = false
    await refresh()
  } catch {
    // 保留验收照片，避免请求失败后重新上传。
  } finally { verifySaving.value = false }
}

// 详情
const detailDialog = reactive({ visible: false })
const detail = reactive({ order: null, logs: [] })
const detailFiles = ref([])
const detailCompletionFiles = ref([])
const detailVerifyFiles = ref([])
async function openDetail(row) {
  const res = await workOrderApi.get(row.id)
  detail.order = res.order
  detail.logs = res.logs || []
  detail.building = res.building
  detail.floor = res.floor
  detailFiles.value = []
  detailCompletionFiles.value = []
  detailVerifyFiles.value = []
  detailDialog.visible = true
  try { detailCompletionFiles.value = await fileApi.list('work_order_finish', row.id) } catch { ElMessage.warning('处理照片加载失败，请重新打开详情') }
  try { detailVerifyFiles.value = await fileApi.list('work_order_verify', row.id) } catch { ElMessage.warning('验收照片加载失败，请重新打开详情') }
  // 手机自助报修传的照片也走通用附件表,这里一并列出来
  try { detailFiles.value = await fileApi.list('work_order', row.id) } catch { detailFiles.value = [] }
}

// 企业微信群机器人:地址存在后端 biz_setting,这里只做读写与测试
const wecom = reactive({ visible: false, webhook: '', enabled: false, saving: false, testing: false })
async function loadWecom() {
  try {
    const d = await workOrderApi.wecomWebhook()
    wecom.webhook = d?.webhook || ''
    wecom.enabled = !!d?.enabled
  } catch {
    wecom.enabled = false   // 读不到不影响建单
  }
}
function openWecom() {
  wecom.visible = true
  loadWecom()
}
async function saveWecom() {
  wecom.saving = true
  try {
    await workOrderApi.saveWecomWebhook(wecom.webhook)
    ElMessage.success(wecom.webhook ? '已保存，后续新建工单会推送到该群' : '已关闭推送')
    await loadWecom()
  } finally {
    wecom.saving = false
  }
}
async function testWecom() {
  wecom.testing = true
  try {
    await workOrderApi.testWecomWebhook()
    ElMessage.success('已发送，请到群里查看')
  } finally {
    wecom.testing = false
  }
}

watch(() => route.query?.highlightId, (val) => {
  if (val && applyHighlight()) {
    activeView.value = 'list'
    load()
  }
})
watch(() => route.query?.createFromRoutineItem, (val) => {
  if (val) openFromRoutineItem(val)
})

onMounted(() => {
  clockTimer = window.setInterval(() => { clock.value = Date.now() }, 60_000)
  // 支持从工单汇总页点状态卡片跳进来时带上筛选
  const s = Number(route.query.status)
  if (s >= 1 && s <= 7) query.status = s
  // 从源记录「关联工单」跳来时按 id 定位,先落条件再取数
  applyHighlight()
  refresh()
  if (route.query?.createFromRoutineItem) {
    openFromRoutineItem(route.query.createFromRoutineItem)
  }
  loadStaff()
  loadUnitOptions()
  loadWecom()
  buildingApi.list().then(rows => { filterBuildings.value = rows || [] }).catch(() => { filterBuildings.value = [] })
  supplierApi.tenantContacts().then(rows => { tenantOptions.value = rows || [] }).catch(() => { tenantOptions.value = [] })
  supplierApi.tenantDirectory().then(rows => { legacyTenants.value = rows || [] }).catch(() => { legacyTenants.value = [] })
})
onUnmounted(() => window.clearInterval(clockTimer))
</script>

<style scoped>
.wo-view-bar {
  display: flex;
  align-items: center;
  margin-bottom: 14px;
}
.wo-view-switch :deep(.el-radio-button__inner) {
  font-weight: 600;
  padding: 8px 20px;
}
.routine-draft-photos { display: flex; flex-wrap: wrap; gap: 6px; width: 100%; }
.routine-draft-tip { width: 100%; font-size: 12px; color: var(--text-secondary); line-height: 1.5; }
.completion-photo-tip { margin: 0 0 10px; color: var(--text-secondary); line-height: 1.6; }
.completion-photos { margin-top: 10px; }
.detail-files { margin-bottom: 16px; }
.detail-files-hd { font-size: 13px; color: var(--text-secondary, #909399); margin-bottom: 6px; }
.wecom-tip { color: var(--text-secondary, #909399); font-size: 13px; line-height: 1.6; }
.stat-row { display: flex; gap: 16px; margin-bottom: 16px; }
.stat-card {
  flex: 1; background: var(--bg-card); border-radius: var(--radius);
  border: 1px solid var(--border); padding: 20px 22px;
  transition: border-color .18s, transform .18s;
}
.stat-label { color: var(--text-secondary); font-size: 13px; margin-bottom: 8px; }
.stat-value { font-size: 24px; font-weight: 600; color: var(--text-title); }
.stat-value.primary { color: #4f46e5; }
.stat-value.success { color: #16a34a; }
.stat-value.warning { color: #ea9a13; }
.stat-value.danger { color: #e5484d; }
.pager { margin-top: 16px; justify-content: flex-end; }
/* 定位到的行加底色。scoped 样式进不到 el-table 内部,要 :deep */
:deep(.source-highlight-row) > td { background: var(--el-color-warning-light-9) !important; }
:deep(.mobile-record-card.source-highlight-row) {
  border-color: var(--el-color-warning-light-5);
  background: var(--el-color-warning-light-9);
}
</style>
