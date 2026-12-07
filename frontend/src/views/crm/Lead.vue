<template>
  <div class="page-container">
    <!-- 顶部双业务线切换按钮：租仓线索 / 发货线索 -->
    <div class="lead-cat-bar">
      <div class="lead-cat-btns">
        <el-button
          :type="leadCategory === 'LEASE' ? 'primary' : 'default'"
          size="large"
          @click="switchLeadCategory('LEASE')"
        >
          租仓线索
        </el-button>
        <el-button
          :type="leadCategory === 'SHIPPING' ? 'warning' : 'default'"
          size="large"
          @click="switchLeadCategory('SHIPPING')"
        >
          发货线索（云仓电商客户）
        </el-button>
      </div>
      <span class="hint">聚焦需求已明晰的重点商机（由「客户管理」立项跟进或直接关联客户档案）；普通客户日常档案请先在「客户管理」维护</span>
    </div>

    <el-alert
      v-if="query.invCustomerId"
      type="info"
      show-icon
      :closable="false"
      style="margin-bottom: 12px"
      :title="`当前仅展示指定客户（#${query.invCustomerId}）关联的重点需求线索`"
    >
      <el-button size="small" link type="primary" @click="clearCustomerFilter">查看全部线索</el-button>
    </el-alert>

    <!-- 统计卡 -->
    <div class="stat-row">
      <el-card class="stat-card" shadow="never">
        <div class="stat-label">总线索</div>
        <div class="stat-value">{{ stats.total }}</div>
      </el-card>
      <el-card class="stat-card" shadow="never">
        <div class="stat-label">当日新增</div>
        <div class="stat-value">{{ stats.todayNew }}</div>
      </el-card>
      <el-card class="stat-card" shadow="never">
        <div class="stat-label">当月新增</div>
        <div class="stat-value">{{ stats.monthNew }}</div>
      </el-card>
      <el-card class="stat-card" shadow="never">
        <div class="stat-label">已流失/暂缓</div>
        <div class="stat-value">{{ stats.invalid }}</div>
      </el-card>
      <el-card class="stat-card" shadow="never">
        <div class="stat-label">月度成交率</div>
        <div class="stat-value">{{ stats.convertRate }}%</div>
      </el-card>
    </div>

    <!-- 查询区 -->
    <details class="search-bar" :open="!isMobile">
      <summary class="search-bar__summary">查询与筛选</summary>
      <el-form :inline="true" :model="query">
        <el-form-item label="客户编号">
          <el-input v-model="query.leadNo" placeholder="如 KH-0001" clearable style="width: 130px" />
        </el-form-item>
        <el-form-item label="客户姓名">
          <el-input v-model="query.contact" placeholder="请输入姓名" clearable style="width: 130px" />
        </el-form-item>
        <el-form-item label="联系电话">
          <el-input v-model="query.phone" placeholder="请输入电话" clearable style="width: 150px" />
        </el-form-item>
        <el-form-item label="公司/店铺">
          <el-input v-model="query.company" placeholder="请输入名称" clearable style="width: 160px" />
        </el-form-item>
        <el-form-item label="客户类型">
          <el-select v-model="query.customerType" placeholder="全部" clearable style="width: 200px">
            <el-option v-for="t in CUSTOMER_TYPE_OPTIONS" :key="t" :label="t" :value="t" />
          </el-select>
        </el-form-item>
        <el-form-item label="客户等级">
          <el-select v-model="query.grade" placeholder="全部" clearable style="width: 150px">
            <el-option v-for="g in GRADE_OPTIONS" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="当前状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 150px">
            <el-option v-for="s in STATUS_OPTIONS" :key="s.value" :label="s.label" :value="s.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="负责人">
          <el-input v-model="query.ownerName" placeholder="跟进负责人" clearable style="width: 120px" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search"><el-icon><Search /></el-icon>查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </details>

    <!-- 表格区 -->
    <div class="table-card">
      <div class="toolbar">
        <div class="toolbar-left">
          <span class="section-title">
            {{ leadCategory === 'SHIPPING' ? '发货线索商机表（云仓/电商发货）' : '租仓线索商机表' }}
            <span class="hint">— 支持行内动态调整商机阶段与进度；「最近跟进」「跟进次数」由跟进记录自动维护</span>
          </span>
          <div v-if="leadCategory === 'SHIPPING'" class="shipping-stage-btns">
            <el-button
              size="small"
              :type="shippingStageTab === 'FOLLOWING' ? 'primary' : 'default'"
              :plain="shippingStageTab !== 'FOLLOWING'"
              @click="switchShippingStage('FOLLOWING')"
            >
              跟进中<span v-if="stats.followingCount != null">（{{ stats.followingCount }}）</span>
            </el-button>
            <el-button
              size="small"
              :type="shippingStageTab === 'COMPLETED' ? 'success' : 'default'"
              :plain="shippingStageTab !== 'COMPLETED'"
              :class="{ 'completed-rainbow-btn': shippingStageTab === 'COMPLETED' }"
              @click="switchShippingStage('COMPLETED')"
            >
              ✨ 已完成<span v-if="stats.completedCount != null">（{{ stats.completedCount }}）</span>
            </el-button>
          </div>
        </div>
        <div>
          <el-button @click="importVisible = true"><el-icon><Upload /></el-icon>导入登记表</el-button>
          <el-button type="primary" @click="openDialog()"><el-icon><Plus /></el-icon>{{ leadCategory === 'SHIPPING' ? '新增发货线索' : '新增租仓线索' }}</el-button>
        </div>
      </div>

      <MobileRecordList v-if="isMobile" :items="list" :loading="loading" empty-text="暂无线索">
        <template #title="{ row }">
          <span :class="{ 'm-rainbow-title': isLeadCompleted(row) }">{{ row.contact || row.company || `线索 #${row.id}` }}</span>
          <span v-if="isLeadCompleted(row)" class="lead-rainbow-pill">✨ {{ statusText(row.status) }}</span>
          <el-tag v-else :type="statusType(row.status)">{{ statusText(row.status) }}</el-tag>
        </template>
        <template #default="{ row }">
          <div class="mobile-record-summary">
            <strong>{{ row.leadNo || '未分配编号' }}</strong>
            <el-tag v-if="row.grade" :type="gradeType(row.grade)" size="small">{{ row.grade }}</el-tag>
            <el-tag v-if="row.channelName" size="small" type="primary" effect="plain">渠道·{{ row.channelName }}</el-tag>
            <el-tag v-if="leadCategory === 'SHIPPING'" :type="row.visited === 1 ? 'success' : 'warning'" size="small" effect="plain">
              {{ row.visited === 1 ? '已拜访' : '未拜访' }}
            </el-tag>
            <el-tag v-if="row.lng && row.lat" size="small" type="success" effect="plain">已定位</el-tag>
          </div>
          <div class="mobile-record-meta">
            <a v-if="row.phone" :href="`tel:${row.phone}`" class="tel-link">{{ row.phone }}</a>
            <span v-else>未填写电话</span>
            · {{ row.company || '未填写公司/店铺' }}
          </div>
          <div v-if="leadCategory === 'SHIPPING'" class="mobile-record-meta">
            电商：{{ [parseEcom(row.ecommerceJson).salesPlatforms, row.goodsType, row.orderVolume ? `日单 ${row.orderVolume}` : ''].filter(Boolean).join(' · ') || '—' }}
          </div>
          <div class="mobile-record-meta">负责人 {{ row.ownerName || '未分配' }} · 下次跟进 {{ row.nextFollow || '—' }}</div>
          <!-- 手机端直调商机阶段与进度条 -->
          <div class="m-stage-box">
            <div class="m-stage-row">
              <span class="m-stage-label">商机阶段</span>
              <el-select
                :model-value="row.status"
                size="small"
                style="flex: 1"
                @change="(st) => changeRowStage(row, st)"
              >
                <el-option v-for="s in STATUS_OPTIONS" :key="s.value" :label="`${s.shortLabel} (${s.percent}%)`" :value="s.value" />
              </el-select>
            </div>
            <el-progress
              :percentage="statusPercent(row.status, row.stagePercent)"
              :status="row.status === 6 ? 'exception' : (row.status === 5 || row.status === 7 ? 'success' : undefined)"
              :stroke-width="7"
            />
          </div>
          <details class="mobile-record-details">
            <summary :aria-label="`查看线索 ${row.leadNo || row.contact || row.company || row.id} 全部信息`">查看全部信息</summary>
            <dl class="mobile-record-fields">
              <div class="mobile-record-field"><dt>客户编号</dt><dd>{{ row.leadNo || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>登记日期</dt><dd>{{ row.registerDate || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>客户姓名</dt><dd>{{ row.contact || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>联系电话</dt><dd>{{ row.phone || '—' }}</dd></div>
              <div class="mobile-record-field mobile-record-field--wide"><dt>公司/店铺</dt><dd>{{ row.company || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>客户来源</dt><dd>{{ row.source || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>客户类型</dt><dd>{{ row.customerType || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>意向合作方式</dt><dd>{{ row.coopMode || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>面积/库容(㎡)</dt><dd>{{ row.demandArea ?? '—' }}</dd></div>
              <div class="mobile-record-field"><dt>主营品类</dt><dd>{{ row.goodsType || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>日均/月单量</dt><dd>{{ row.orderVolume ?? '—' }}</dd></div>
              <div class="mobile-record-field"><dt>意向合作周期</dt><dd>{{ row.coopPeriod || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>心理价位</dt><dd>{{ row.budgetPrice ?? '—' }}</dd></div>
              <div class="mobile-record-field mobile-record-field--wide"><dt>意向园区/仓库</dt><dd>{{ row.intentPark || '—' }}</dd></div>
              <div class="mobile-record-field mobile-record-field--wide"><dt>所在地区</dt><dd>{{ row.region || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>客户等级</dt><dd>{{ row.grade || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>负责人</dt><dd>{{ row.ownerName || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>当前状态</dt><dd>{{ statusText(row.status) }}</dd></div>
              <div class="mobile-record-field"><dt>最近跟进</dt><dd>{{ row.lastFollowDate || '—' }}</dd></div>
              <div class="mobile-record-field"><dt>跟进次数</dt><dd>{{ row.followCount ?? '—' }}</dd></div>
              <div class="mobile-record-field mobile-record-field--wide"><dt>下次跟进计划</dt><dd>{{ row.nextFollow || '—' }}</dd></div>
              <div class="mobile-record-field mobile-record-field--wide"><dt>跟进记录速记</dt><dd>{{ row.remark || '—' }}</dd></div>
            </dl>
          </details>
        </template>
        <template #actions="{ row }">
          <el-button :aria-label="`查看线索 ${row.leadNo || row.contact || row.company || row.id} 跟进记录`" link type="primary" @click="openFollow(row)">跟进记录</el-button>
          <el-button :aria-label="`编辑线索 ${row.leadNo || row.contact || row.company || row.id}`" link type="primary" @click="openDialog(row)">编辑</el-button>
          <el-button v-if="!row.invCustomerId && row.status !== 5 && row.status !== 7" :aria-label="`将线索 ${row.leadNo || row.contact || row.company || row.id} 转为客户`" link type="success" @click="convert(row)">关联客户</el-button>
          <el-popconfirm title="确认删除该线索?" @confirm="remove(row.id)">
            <template #reference><el-button :aria-label="`删除线索 ${row.leadNo || row.contact || row.company || row.id}`" link type="danger">删除</el-button></template>
          </el-popconfirm>
        </template>
      </MobileRecordList>
      <el-table v-else :data="list" v-loading="loading" border :row-class-name="leadRowClass">
        <el-table-column type="index" label="序号" width="70" />
        <el-table-column prop="leadNo" label="客户编号" width="110" fixed />
        <el-table-column prop="registerDate" label="登记日期" width="110" />
        <el-table-column prop="contact" label="客户姓名" width="100" fixed />
        <el-table-column prop="phone" label="联系电话" width="130" />
        <el-table-column prop="company" label="公司/店铺" min-width="150" show-overflow-tooltip />
        <el-table-column label="来源/渠道" width="145" show-overflow-tooltip>
          <template #default="{ row }">
            <el-tag v-if="row.channelName" size="small" type="primary" effect="plain" style="margin-right: 4px">渠道</el-tag>
            <span>{{ row.channelName || row.source || '—' }}</span>
          </template>
        </el-table-column>
        <template v-if="leadCategory === 'SHIPPING'">
          <el-table-column label="销售平台" min-width="125" show-overflow-tooltip>
            <template #default="{ row }">{{ parseEcom(row.ecommerceJson).salesPlatforms || '—' }}</template>
          </el-table-column>
          <el-table-column prop="goodsType" label="主营品类" width="115" show-overflow-tooltip />
          <el-table-column prop="orderVolume" label="日均单量" width="115" />
          <el-table-column label="SKU / 仓配现状" min-width="140" show-overflow-tooltip>
            <template #default="{ row }">
              {{ [parseEcom(row.ecommerceJson).skuCount, parseEcom(row.ecommerceJson).warehouseMode].filter(Boolean).join(' · ') || '—' }}
            </template>
          </el-table-column>
          <el-table-column label="拜访/定位" width="125" align="center">
            <template #default="{ row }">
              <el-tag :type="row.visited === 1 ? 'success' : 'warning'" size="small" effect="plain">
                {{ row.visited === 1 ? '已拜访' : '未拜访' }}
              </el-tag>
              <el-tag v-if="row.lng && row.lat" type="primary" size="small" effect="plain" style="margin-left: 3px">已定位</el-tag>
            </template>
          </el-table-column>
        </template>
        <template v-else>
          <el-table-column prop="customerType" label="客户类型" min-width="140" show-overflow-tooltip />
          <el-table-column prop="coopMode" label="意向合作方式" min-width="135" show-overflow-tooltip />
          <el-table-column prop="demandArea" label="面积/库容(㎡)" width="115" />
          <el-table-column prop="budgetPrice" label="心理价位" width="110" show-overflow-tooltip />
          <el-table-column prop="intentPark" label="意向园区/仓库" min-width="135" show-overflow-tooltip />
        </template>
        <el-table-column prop="region" label="所在地区" min-width="125" show-overflow-tooltip />
        <el-table-column label="等级" width="76" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.grade" :type="gradeType(row.grade)" size="small">{{ row.grade.charAt(0) }}</el-tag>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column prop="ownerName" label="负责人" width="90" />
        <el-table-column label="商机阶段与进度" width="215">
          <template #default="{ row }">
            <div class="stage-cell">
              <el-select
                :model-value="row.status"
                size="small"
                style="width: 128px"
                @change="(st) => changeRowStage(row, st)"
              >
                <el-option v-for="s in STATUS_OPTIONS" :key="s.value" :label="`${s.shortLabel} (${s.percent}%)`" :value="s.value" />
              </el-select>
              <el-progress
                :percentage="statusPercent(row.status, row.stagePercent)"
                :status="row.status === 6 ? 'exception' : (row.status === 5 || row.status === 7 ? 'success' : undefined)"
                :stroke-width="6"
                style="width: 100%; margin-top: 4px"
              />
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="lastFollowDate" label="最近跟进" width="110" />
        <el-table-column prop="followCount" label="跟进次数" width="100" align="center" />
        <el-table-column prop="nextFollow" label="下次跟进计划" width="170" />
          <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openFollow(row)">跟进记录</el-button>
            <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
            <el-button v-if="!row.invCustomerId && row.status !== 5 && row.status !== 7" link type="success" @click="convert(row)">同步客户</el-button>
            <el-popconfirm title="确认删除该线索?" @confirm="remove(row.id)">
              <template #reference><el-button link type="danger">删除</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination class="pager" background layout="total, prev, pager, next, sizes"
                     :total="total" v-model:current-page="query.pageNo"
                     v-model:page-size="query.pageSize" :page-sizes="[10, 20, 50]" @change="load" />
    </div>

    <!-- 新增/编辑 -->
    <el-dialog v-model="dialogVisible" :title="form.id ? `编辑线索 ${form.leadNo || ''}` : '新增重点需求线索'" width="880px">
      <el-form :model="form" label-width="130px" ref="formRef" :rules="rules">
        <el-alert
          v-if="!form.id"
          type="info"
          :closable="false"
          show-icon
          style="margin-bottom: 12px"
          title="建议先在下方选择「关联客户档案」，系统会自动带入该客户的联系人、电话、公司、来源渠道与定位，您只需补充本次明确的需求要点与阶段即可。"
        />
        <el-divider content-position="left">关联客户与基本信息</el-divider>
        <el-row :gutter="16">
          <el-col :span="14">
            <el-form-item label="关联招商客户">
              <el-select
                v-model="form.invCustomerId"
                clearable
                filterable
                placeholder="选择客户管理中的客户（选中自动带入档案信息）"
                style="width: 100%"
                @change="onCustomerPick"
              >
                <el-option
                  v-for="c in invCustomerList"
                  :key="c.id"
                  :label="`${c.customerNo || ''} ${c.name}${c.contact ? ' · ' + c.contact : ''}（${c.bizType === 'ECOMMERCE' ? '电商' : '租仓'}）`"
                  :value="c.id"
                />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="10">
            <el-form-item label="关联渠道人员">
              <el-select v-model="form.channelId" clearable filterable placeholder="选填：中介/同行/伙伴" style="width: 100%" @change="onChannelPick">
                <el-option v-for="ch in channelList" :key="ch.id" :label="`[${ch.channelCategory || '中介'}] ${ch.name}`" :value="ch.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="登记日期" prop="registerDate">
              <el-date-picker v-model="form.registerDate" type="date" value-format="YYYY-MM-DD"
                              placeholder="选择日期" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="客户来源">
              <el-select v-model="form.source" placeholder="请选择" clearable style="width: 100%">
                <el-option v-for="s in SOURCE_OPTIONS" :key="s" :label="s" :value="s" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="客户姓名" prop="contact">
              <el-input v-model="form.contact" placeholder="如：陈总" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="联系电话">
              <el-input v-model="form.phone" placeholder="手机号" />
            </el-form-item>
          </el-col>
          <el-col :span="16">
            <el-form-item label="公司名称/店铺名称">
              <el-input v-model="form.company" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="客户类型">
              <el-select v-model="form.customerType" placeholder="请选择" clearable style="width: 100%">
                <el-option v-for="t in CUSTOMER_TYPE_OPTIONS" :key="t" :label="t" :value="t" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="意向合作方式">
              <el-select v-model="form.coopMode" placeholder="请选择" clearable style="width: 100%">
                <el-option v-for="m in COOP_MODE_OPTIONS" :key="m" :label="m" :value="m" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>

        <template v-if="form.leadCategory === 'SHIPPING'">
          <el-divider content-position="left">发货线索 · 电商/云仓发货需求</el-divider>
          <el-row :gutter="16">
            <el-col :span="24">
              <el-form-item label="销售平台">
                <el-checkbox-group v-model="ecomForm.salesPlatforms">
                  <el-checkbox v-for="v in ECOM_PLATFORM_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item label="销售品类">
                <el-checkbox-group v-model="ecomForm.productCategories">
                  <el-checkbox v-for="v in ECOM_CATEGORY_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item label="产品重量段">
                <el-checkbox-group v-model="ecomForm.productWeights">
                  <el-checkbox v-for="v in ECOM_WEIGHT_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="SKU 数量">
                <el-select v-model="ecomForm.skuCount" clearable allow-create filterable style="width: 100%">
                  <el-option v-for="v in ECOM_SKU_OPTIONS" :key="v" :label="v" :value="v" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="日均单量">
                <el-select v-model="form.orderVolume" clearable allow-create filterable style="width: 100%">
                  <el-option v-for="v in ECOM_DAILY_ORDER_OPTIONS" :key="v" :label="v" :value="v" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="平均包裹件数">
                <el-select v-model="ecomForm.itemsPerParcel" clearable allow-create filterable style="width: 100%">
                  <el-option v-for="v in ECOM_ITEMS_PER_PARCEL_OPTIONS" :key="v" :label="v" :value="v" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="目前仓配方式">
                <el-select v-model="ecomForm.warehouseMode" clearable style="width: 100%">
                  <el-option v-for="v in ECOM_WAREHOUSE_MODE_OPTIONS" :key="v" :label="v" :value="v" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="16">
              <el-form-item label="指定/合作快递">
                <el-checkbox-group v-model="ecomForm.couriers">
                  <el-checkbox v-for="v in ECOM_COURIER_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item label="核心痛点">
                <el-checkbox-group v-model="ecomForm.painPoints">
                  <el-checkbox v-for="v in ECOM_PAIN_POINT_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
          </el-row>
        </template>

        <el-divider content-position="left">需求与地理定位</el-divider>
        <el-row :gutter="16">
          <el-col v-if="form.leadCategory !== 'SHIPPING'" :span="8">
            <el-form-item label="面积/库容(㎡)">
              <el-input v-model="form.demandArea" placeholder="如：5000" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="主营品类/货物">
              <el-input v-model="form.goodsType" placeholder="如：化妆品" />
            </el-form-item>
          </el-col>
          <el-col v-if="form.leadCategory !== 'SHIPPING'" :span="8">
            <el-form-item label="日均/月发货量">
              <el-input v-model="form.orderVolume" placeholder="如：1万单" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="意向合作周期">
              <el-input v-model="form.coopPeriod" placeholder="如：1年" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="预算/心理价位">
              <el-input v-model="form.budgetPrice" placeholder="如：7元/㎡·月" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="意向园区/仓库">
              <el-input v-model="form.intentPark" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="客户所在地区">
              <el-input v-model="form.region" placeholder="如：广州市海珠区…" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="详细地址">
              <el-input v-model="form.address" placeholder="客户公司/仓库详细地址" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="地图定位">
              <AmapLocationPicker
                v-model:lng="form.lng"
                v-model:lat="form.lat"
                v-model:address="form.address"
                v-model:region="form.region"
              />
            </el-form-item>
          </el-col>
        </el-row>

        <el-divider content-position="left">跟进管理与阶段进度</el-divider>
        <el-row :gutter="16">
          <el-col :span="8">
            <el-form-item label="客户等级">
              <el-select v-model="form.grade" placeholder="请选择" clearable style="width: 100%">
                <el-option v-for="g in GRADE_OPTIONS" :key="g" :label="g" :value="g" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="跟进负责人">
              <el-input v-model="form.ownerName" placeholder="如：丁超" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="是否已拜访">
              <el-radio-group v-model="form.visited">
                <el-radio :value="1">已拜访</el-radio>
                <el-radio :value="0">未拜访</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="当前阶段" prop="status">
              <el-select v-model="form.status" style="width: 100%" @change="(st) => (form.stagePercent = statusPercent(st))">
                <el-option v-for="s in STATUS_OPTIONS" :key="s.value" :label="`${s.label}（${s.percent}%）`" :value="s.value" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="阶段完成比例">
              <el-slider v-model="form.stagePercent" :step="5" show-input input-size="small" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="下次跟进计划">
              <el-date-picker v-model="form.nextFollow" type="datetime" value-format="YYYY-MM-DD HH:mm:ss"
                              placeholder="选择时间" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="跟进记录速记">
              <el-input v-model="form.remark" type="textarea" :rows="2"
                        placeholder="随手记；逐次明细请用列表里的「跟进记录」" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="附件">
              <FileUpload v-model="attachFiles" biz-type="crm_lead" :biz-id="form.id" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 导入 -->
    <el-dialog v-model="importVisible" title="导入客户信息登记表" width="560px" @close="importResult = null">
      <el-alert type="info" :closable="false" show-icon style="margin-bottom: 14px"
                title="按表头文字认列，不要求列顺序一致；只读取「客户信息登记表」这一页。同姓名+电话已存在的会自动跳过，重复导入不会产生副本。" />
      <el-upload drag :auto-upload="false" :limit="1" accept=".xlsx,.xls"
                 :on-change="onFileChange" :on-remove="() => (importFile = null)" :file-list="[]">
        <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
        <div class="el-upload__text">把 Excel 拖到这里，或<em>点击选择</em></div>
        <template #tip><div class="el-upload__tip">支持 .xlsx / .xls</div></template>
      </el-upload>
      <div v-if="importFile" class="picked">已选择：{{ importFile.name }}</div>

      <div v-if="importResult" class="import-result">
        <el-descriptions :column="3" border size="small">
          <el-descriptions-item label="导入成功">{{ importResult.imported }} 条</el-descriptions-item>
          <el-descriptions-item label="重复跳过">{{ importResult.skipped }} 条</el-descriptions-item>
          <el-descriptions-item label="失败">{{ importResult.errors.length }} 条</el-descriptions-item>
        </el-descriptions>
        <ul v-if="importResult.errors.length" class="err-list">
          <li v-for="(e, i) in importResult.errors" :key="i">{{ e }}</li>
        </ul>
      </div>

      <template #footer>
        <el-button @click="importVisible = false">关闭</el-button>
        <el-button type="primary" :loading="importing" :disabled="!importFile" @click="doImport">开始导入</el-button>
      </template>
    </el-dialog>

    <LeadFollowDrawer v-model="followVisible" :lead="currentLead" @saved="load" />
  </div>
</template>

<script setup>
import { parkToday as today } from '@/utils/parkDate'
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { leadApi } from '@/api/crm'
import request from '@/utils/request'
import { fileApi } from '@/api/file'
import FileUpload from '@/components/FileUpload.vue'
import LeadFollowDrawer from './LeadFollowDrawer.vue'
import AmapLocationPicker from './AmapLocationPicker.vue'
import MobileRecordList from '@/components/MobileRecordList.vue'
import { useResponsive } from '@/composables/useResponsive'
import {
  SOURCE_OPTIONS, CUSTOMER_TYPE_OPTIONS, COOP_MODE_OPTIONS, GRADE_OPTIONS, STATUS_OPTIONS,
  ECOM_PLATFORM_OPTIONS, ECOM_CATEGORY_OPTIONS, ECOM_WEIGHT_OPTIONS, ECOM_SKU_OPTIONS,
  ECOM_DAILY_ORDER_OPTIONS, ECOM_ITEMS_PER_PARCEL_OPTIONS, ECOM_COURIER_OPTIONS,
  ECOM_WAREHOUSE_MODE_OPTIONS, ECOM_PAIN_POINT_OPTIONS,
  statusText, statusType, statusPercent, gradeType
} from './leadOptions'

const route = useRoute()
const router = useRouter()
const { isMobile } = useResponsive()

const leadCategory = ref('LEASE')
const shippingStageTab = ref('COMPLETED') // 发货线索商机表默认显示「已完成」
const loading = ref(false)
const list = ref([])
const total = ref(0)
const stats = ref({ total: 0, todayNew: 0, monthNew: 0, invalid: 0, convertRate: 0, followingCount: 0, completedCount: 0 })

function isLeadCompleted(row) {
  if (!row) return false
  const st = Number(row.status)
  return st === 5 || st === 7 || Number(row.stagePercent) >= 100
}

function leadRowClass({ row }) {
  return isLeadCompleted(row) ? 'lead-completed-rainbow' : ''
}

function switchShippingStage(tab) {
  if (shippingStageTab.value === tab) return
  shippingStageTab.value = tab
  query.status = null
  query.pageNo = 1
  load()
}
const channelList = ref([])
const invCustomerList = ref([])

const defaultQuery = () => ({
  pageNo: 1, pageSize: 10,
  leadNo: '', contact: '', phone: '', company: '',
  customerType: '', grade: '', status: null, ownerName: '', invCustomerId: null
})
const query = reactive(defaultQuery())

function clearCustomerFilter() {
  query.invCustomerId = null
  query.pageNo = 1
  router.replace({ path: '/crm/lead' })
  load()
}

function switchLeadCategory(cat) {
  if (leadCategory.value === cat) return
  leadCategory.value = cat
  query.pageNo = 1
  load()
  loadStats()
}

async function load() {
  loading.value = true
  try {
    const params = { ...query, leadCategory: leadCategory.value }
    if (leadCategory.value === 'SHIPPING' && query.status == null) {
      params.stageGroup = shippingStageTab.value
    }
    const res = await leadApi.page(params)
    list.value = res.records || []
    total.value = res.total || 0
  } finally {
    loading.value = false
  }
}
async function loadStats() {
  try { stats.value = await leadApi.stats({ leadCategory: leadCategory.value }) } catch (e) { /* 统计失败不挡列表 */ }
}
function search() { query.pageNo = 1; load() }
function reset() { Object.assign(query, defaultQuery()); load() }

function parseEcom(json) {
  if (!json) return {}
  try { return JSON.parse(json) || {} } catch { return {} }
}

async function changeRowStage(row, nextStatus) {
  const pct = statusPercent(nextStatus)
  await leadApi.updateStage(row.id, { status: nextStatus, stagePercent: pct })
  row.status = nextStatus
  row.stagePercent = pct
  ElMessage.success(`阶段已更新为「${statusText(nextStatus)}」（${pct}%）`)
  loadStats()
  if (leadCategory.value === 'SHIPPING') {
    load()
  }
}

async function loadPickerRefs() {
  try { channelList.value = await request.get('/crm/channel/list') || [] } catch { /* ignore */ }
  try { invCustomerList.value = await request.get('/crm/inv-customer/list') || [] } catch { /* ignore */ }
}

// 新增/编辑
const formRef = ref()
const dialogVisible = ref(false)
const saving = ref(false)
const defaultForm = () => ({
  id: null, leadNo: '', leadCategory: leadCategory.value, registerDate: today(), source: '', contact: '', phone: '', company: '',
  customerType: '', coopMode: '', demandArea: '', goodsType: '', orderVolume: '', coopPeriod: '',
  budgetPrice: '', intentPark: '', region: '', address: '', lng: null, lat: null,
  grade: '', ownerName: '', status: 1, stagePercent: 15, visited: 0,
  channelId: null, channelName: '', invCustomerId: null,
  nextFollow: '', remark: '', ecommerceJson: ''
})
const form = reactive(defaultForm())
const ecomForm = reactive({
  salesPlatforms: [], productCategories: [], productWeights: [], skuCount: '', itemsPerParcel: '',
  warehouseMode: '', couriers: [], painPoints: []
})
const attachFiles = ref([])
const rules = {
  contact: [{ required: true, message: '请填写客户姓名', trigger: 'blur' }],
  registerDate: [{ required: true, message: '请选择登记日期', trigger: 'change' }],
  status: [{ required: true, message: '请选择当前状态', trigger: 'change' }]
}

function onChannelPick(cid) {
  const ch = channelList.value.find((c) => String(c.id) === String(cid))
  form.channelName = ch ? ch.name : ''
}

function onCustomerPick(custId) {
  const c = invCustomerList.value.find((item) => String(item.id) === String(custId))
  if (!c) return
  form.company = c.name || form.company
  form.contact = c.contact || c.name || form.contact
  form.phone = c.phone || form.phone
  form.source = c.source || (c.channelId ? '渠道引荐' : form.source)
  if (c.channelId) {
    form.channelId = c.channelId
    form.channelName = c.channelName || ''
  }
  form.demandArea = c.demandArea || form.demandArea
  form.coopMode = c.coopMode || form.coopMode
  form.budgetPrice = c.budgetPrice || form.budgetPrice
  form.coopPeriod = c.coopPeriod || form.coopPeriod
  form.intentPark = c.intentPark || form.intentPark
  form.goodsType = c.productCategories || c.industry || form.goodsType
  form.orderVolume = c.dailyOrders || form.orderVolume
  form.region = c.region || form.region
  form.address = c.address || form.address
  if (c.lng != null) form.lng = c.lng
  if (c.lat != null) form.lat = c.lat
  form.grade = c.grade || form.grade
  form.ownerName = c.ownerName || form.ownerName
  if (c.visited != null) form.visited = c.visited
  if (c.bizType === 'ECOMMERCE') {
    ecomForm.salesPlatforms = splitCsv(c.salesPlatforms)
    ecomForm.productCategories = splitCsv(c.productCategories)
    ecomForm.productWeights = splitCsv(c.productWeights)
    ecomForm.skuCount = c.skuCount || ''
    ecomForm.itemsPerParcel = c.itemsPerParcel || ''
    ecomForm.warehouseMode = c.warehouseMode || ''
    ecomForm.couriers = splitCsv(c.couriers)
    ecomForm.painPoints = splitCsv(c.painPoints)
  }
}

const splitCsv = (s) => (s ? String(s).split(/[、,，]/).map((x) => x.trim()).filter(Boolean) : [])

async function openDialog(row) {
  Object.assign(form, defaultForm())
  Object.assign(ecomForm, {
    salesPlatforms: [], productCategories: [], productWeights: [], skuCount: '', itemsPerParcel: '',
    warehouseMode: '', couriers: [], painPoints: []
  })
  attachFiles.value = []
  loadPickerRefs()
  if (row) {
    const detail = await leadApi.get(row.id)
    Object.assign(form, detail)
    form.leadCategory = detail?.leadCategory || leadCategory.value
    form.stagePercent = statusPercent(detail?.status, detail?.stagePercent)
    const ec = parseEcom(detail?.ecommerceJson)
    ecomForm.salesPlatforms = splitCsv(ec.salesPlatforms)
    ecomForm.productCategories = splitCsv(ec.productCategories)
    ecomForm.productWeights = splitCsv(ec.productWeights)
    ecomForm.skuCount = ec.skuCount || ''
    ecomForm.itemsPerParcel = ec.itemsPerParcel || ''
    ecomForm.warehouseMode = ec.warehouseMode || ''
    ecomForm.couriers = splitCsv(ec.couriers)
    ecomForm.painPoints = splitCsv(ec.painPoints)
    try { attachFiles.value = await fileApi.list('crm_lead', row.id) } catch (e) { /* 忽略 */ }
  }
  dialogVisible.value = true
}

async function submit() {
  await formRef.value.validate()
  saving.value = true
  try {
    if (form.leadCategory === 'SHIPPING') {
      if (!form.goodsType && ecomForm.productCategories.length) {
        form.goodsType = ecomForm.productCategories.join('、')
      }
      form.ecommerceJson = JSON.stringify({
        salesPlatforms: ecomForm.salesPlatforms.join('、'),
        productCategories: ecomForm.productCategories.join('、'),
        productWeights: ecomForm.productWeights.join('、'),
        skuCount: ecomForm.skuCount,
        itemsPerParcel: ecomForm.itemsPerParcel,
        warehouseMode: ecomForm.warehouseMode,
        couriers: ecomForm.couriers.join('、'),
        painPoints: ecomForm.painPoints.join('、')
      })
    }
    let leadId = form.id
    if (form.id) {
      await leadApi.update(form)
      ElMessage.success('已保存')
    } else {
      leadId = await leadApi.add(form)
      ElMessage.success('新增成功，客户编号已自动生成')
    }
    // 先传后回填:新建时上传的附件此刻才拿到 bizId
    const pendingIds = (attachFiles.value || []).filter((f) => f && f.id && !f.bizId).map((f) => f.id)
    if (pendingIds.length > 0) {
      try {
        await fileApi.attach('crm_lead', leadId, pendingIds)
      } catch (e) {
        ElMessage.warning('线索已保存，但附件关联失败，请在编辑里重新上传')
      }
    }
    dialogVisible.value = false
    await Promise.all([load(), loadStats()])
  } finally {
    saving.value = false
  }
}

// 转客户:后端置为「已签约/已成交」并同步创建独立「客户管理」档案
async function convert(row) {
  await leadApi.convert(row.id)
  ElMessage.success('已转为客户，状态置为已签约并同步到「客户管理」')
  await Promise.all([load(), loadStats()])
}

async function remove(id) {
  await leadApi.remove(id)
  ElMessage.success('已删除')
  await Promise.all([load(), loadStats()])
}

// 跟进记录
const followVisible = ref(false)
const currentLead = ref(null)
function openFollow(row) {
  currentLead.value = row
  followVisible.value = true
}

// 导入
const importVisible = ref(false)
const importing = ref(false)
const importFile = ref(null)
const importResult = ref(null)
function onFileChange(f) {
  importFile.value = f.raw
  importResult.value = null
}
async function doImport() {
  importing.value = true
  try {
    const fd = new FormData()
    fd.append('file', importFile.value)
    importResult.value = await leadApi.importExcel(fd)
    ElMessage.success(`导入完成：成功 ${importResult.value.imported} 条`)
    importFile.value = null
    await Promise.all([load(), loadStats()])
  } finally {
    importing.value = false
  }
}

onMounted(() => {
  if (route.query.leadCategory === 'SHIPPING' || route.query.leadCategory === 'LEASE') {
    leadCategory.value = route.query.leadCategory
  }
  if (route.query.invCustomerId) {
    const cid = Number(route.query.invCustomerId)
    if (Number.isFinite(cid) && cid > 0) query.invCustomerId = cid
  }
  load()
  loadStats()
})
</script>

<style scoped>
.lead-cat-bar {
  display: flex; align-items: center; justify-content: space-between;
  flex-wrap: wrap; gap: 10px; margin-bottom: 12px;
  padding: 10px 14px; background: var(--el-fill-color-blank);
  border: 1px solid var(--el-border-color-lighter); border-radius: 10px;
}
.lead-cat-btns { display: flex; gap: 10px; flex-wrap: wrap; }
.stage-cell { display: flex; flex-direction: column; align-items: flex-start; }
.m-stage-box {
  margin-top: 10px; padding: 8px 10px; border-radius: 8px;
  background: var(--bg-subtle, #f7f8fc); border: 1px solid var(--border, #ebedf0);
  display: flex; flex-direction: column; gap: 6px;
}
.m-stage-row { display: flex; align-items: center; gap: 8px; }
.m-stage-label { font-size: 12px; font-weight: 600; color: var(--text-secondary); flex-shrink: 0; }
.tel-link { color: var(--el-color-primary); text-decoration: none; font-weight: 500; }
.stat-row { display: flex; gap: 12px; margin-bottom: 14px; flex-wrap: wrap; }
.stat-card { flex: 1; min-width: 150px; }
.stat-label { font-size: 13px; color: #909399; }
.stat-value { font-size: 24px; font-weight: 700; color: #303133; margin-top: 4px; }
.section-title { font-size: 15px; font-weight: 600; color: #303133; }
.hint { font-size: 13px; font-weight: 400; color: #909399; }
.toolbar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; gap: 10px; flex-wrap: wrap; }
.toolbar-left { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.shipping-stage-btns { display: inline-flex; align-items: center; gap: 6px; }
.completed-rainbow-btn {
  border: none !important;
  color: #fff !important;
  font-weight: 600;
  background: linear-gradient(120deg, #ff5e9c, #ff9a44, #22c55e, #38bdf8, #a855f7, #ff5e9c) !important;
  background-size: 300% 300% !important;
  animation: lead-rainbow-flow 5s ease infinite;
  box-shadow: 0 3px 10px rgba(168, 85, 247, 0.28);
}
.lead-rainbow-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  color: #fff;
  background: linear-gradient(120deg, #ff5e9c, #ff9a44, #22c55e, #38bdf8, #a855f7, #ff5e9c);
  background-size: 300% 300%;
  animation: lead-rainbow-flow 5s ease infinite;
}
.m-rainbow-title {
  background: linear-gradient(90deg, #db2777, #ea580c, #059669, #2563eb, #7c3aed);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  font-weight: 700;
}
:deep(.el-table__body tr.lead-completed-rainbow) {
  background: linear-gradient(
    115deg,
    rgba(255, 196, 224, 0.52) 0%,
    rgba(255, 232, 179, 0.52) 20%,
    rgba(178, 245, 212, 0.52) 40%,
    rgba(179, 229, 255, 0.52) 60%,
    rgba(221, 196, 255, 0.52) 80%,
    rgba(255, 196, 224, 0.52) 100%
  ) !important;
  background-size: 320% 320% !important;
  animation: lead-rainbow-flow 6.5s ease infinite;
}
:deep(.el-table__body tr.lead-completed-rainbow > td.el-table__cell) {
  background: transparent !important;
  border-bottom-color: rgba(168, 85, 247, 0.22) !important;
}
:deep(.el-table__body tr.lead-completed-rainbow > td.el-table-fixed-column--left),
:deep(.el-table__body tr.lead-completed-rainbow > td.el-table-fixed-column--right) {
  background: linear-gradient(
    115deg,
    rgba(255, 214, 234, 0.92),
    rgba(255, 240, 204, 0.92),
    rgba(206, 248, 226, 0.92),
    rgba(206, 238, 255, 0.92),
    rgba(232, 214, 255, 0.92)
  ) !important;
  background-size: 320% 320% !important;
  animation: lead-rainbow-flow 6.5s ease infinite;
}
:deep(.el-table__body tr.lead-completed-rainbow > td.el-table__cell:first-child) {
  box-shadow: inset 4px 0 0 0 #a855f7;
}
:deep(.el-table__body tr.lead-completed-rainbow:hover > td.el-table__cell) {
  background: rgba(255, 255, 255, 0.25) !important;
}
@keyframes lead-rainbow-flow {
  0% { background-position: 0% 50%; }
  50% { background-position: 100% 50%; }
  100% { background-position: 0% 50%; }
}
.pager { margin-top: 16px; justify-content: flex-end; }
.picked { margin-top: 10px; font-size: 13px; color: #606266; }
.import-result { margin-top: 14px; }
.err-list { margin: 10px 0 0; padding-left: 18px; color: #f56c6c; font-size: 13px; max-height: 160px; overflow: auto; }
@media (max-width: 767px) {
  .lead-cat-bar { padding: 10px 12px; gap: 8px; }
  .lead-cat-btns { width: 100%; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .lead-cat-btns .el-button { margin-left: 0; width: 100%; padding-inline: 8px; font-size: 13px; }
  .toolbar > div { width: 100%; display: flex; gap: 8px; }
  .toolbar > div .el-button { flex: 1; }
}
</style>
