<template>
  <div class="plant-archive">
    <!-- 生态资产 KPI -->
    <div class="plant-kpi-grid">
      <div class="pk-card"><span>建档苗木种类</span><strong>{{ summary.total || 0 }}</strong></div>
      <div class="pk-card"><span>图纸已定位</span><strong>{{ summary.locatedCount || 0 }} / {{ summary.total || 0 }}</strong></div>
      <div class="pk-card ok"><span>健康生长</span><strong>{{ summary.healthyCount || 0 }}</strong></div>
      <div class="pk-card" :class="{ warn: (summary.alertCount || 0) > 0 }">
        <span>需关注 / 病虫害预警</span>
        <strong>{{ summary.alertCount || 0 }}</strong>
      </div>
      <div class="pk-card"><span>已建实景照片</span><strong>{{ summary.withPhotoCount || 0 }} / {{ summary.total || 0 }}</strong></div>
    </div>

    <!-- 分类筛选条 -->
    <div class="cat-strip">
      <button type="button" class="cat-pill" :class="{ active: !filter.category }" @click="setCategory('')">
        <span>全部苗木</span><span class="cnt">{{ allCount }}</span>
      </button>
      <button v-for="c in CATEGORIES" :key="c" type="button" class="cat-pill"
              :class="{ active: filter.category === c }" @click="setCategory(c)">
        <span>{{ c }}</span><span class="cnt">{{ categoryCounts[c] || 0 }}</span>
      </button>
    </div>

    <!-- 工具栏 -->
    <div class="plant-toolbar">
      <div class="pt-left">
        <el-input v-model="filter.keyword" placeholder="搜索苗木名 / 别名 / 学名 / 位置" clearable size="small" style="width: 230px" @keyup.enter="load" @clear="load" />
        <el-select v-model="filter.zoneName" placeholder="全部位置" clearable size="small" style="width: 155px" @change="load">
          <el-option v-for="z in zones" :key="z" :label="z" :value="z" />
        </el-select>
        <el-select v-model="filter.healthStatus" placeholder="全部健康状态" clearable size="small" style="width: 135px" @change="load">
          <el-option label="健康生长" value="HEALTHY" />
          <el-option label="需关注/预警" value="ALERT" />
          <el-option label="病虫害预警" value="PEST_ALERT" />
          <el-option label="衰弱/枯萎" value="WEAK" />
        </el-select>
        <el-radio-group v-model="viewStyle" size="small">
          <el-radio-button value="grid">图鉴卡片</el-radio-button>
          <el-radio-button value="table">清单表格</el-radio-button>
          <el-radio-button value="map">苗木地图</el-radio-button>
        </el-radio-group>
      </div>
      <div class="pt-right">
        <el-button size="small" plain @click="toggleSelectAll">
          {{ allVisibleSelected ? '取消全选' : `全选当前 (${records.length})` }}
        </el-button>
        <el-button size="small" type="success" :disabled="!selectedIds.length" @click="openGenTemplateDialog">
          <el-icon><MagicStick /></el-icon>一键生成养护模板{{ selectedIds.length ? ` (${selectedIds.length})` : '' }}
        </el-button>
        <el-button size="small" type="primary" @click="openEditDialog(null)">
          <el-icon><Plus /></el-icon>新增苗木建档
        </el-button>
      </div>
    </div>

    <!-- 图鉴卡片视图 -->
    <div v-if="viewStyle === 'grid'" v-loading="loading" class="plant-grid">
      <div v-for="p in records" :key="p.id" class="plant-card" :class="{ selected: isSelected(p.id), alert: p.healthStatus !== 'HEALTHY' }">
        <div class="pc-cover" @click="openDetail(p)">
          <img v-if="coverUrl(p)" :src="coverUrl(p)" :alt="p.name" class="pc-img" />
          <div v-else class="pc-placeholder" :class="catClass(p.category)">
            <span class="pc-icon">{{ catEmoji(p.category) }}</span>
            <span class="pc-ph-cat">{{ p.category }}</span>
          </div>
          <div class="pc-check" @click.stop="toggleSelect(p.id)">
            <el-checkbox :model-value="isSelected(p.id)" @change="() => {}" />
          </div>
          <el-tag :type="healthMeta(p.healthStatus).type" effect="dark" size="small" class="pc-health">
            {{ healthMeta(p.healthStatus).label }}
          </el-tag>
          <span class="pc-code">{{ p.code }}</span>
        </div>

        <div class="pc-body" @click="openDetail(p)">
          <div class="pc-title-row">
            <strong class="pc-name" :title="p.name">{{ p.name }}</strong>
            <span v-if="p.aliasName" class="pc-alias">{{ p.aliasName }}</span>
          </div>
          <div v-if="p.scientificName && p.scientificName !== '—'" class="pc-latin">{{ p.scientificName }}</div>
          <div class="pc-tags">
            <el-tag size="small" type="success" effect="plain">{{ p.zoneName || '未分区' }}</el-tag>
            <el-tag size="small" effect="plain">{{ p.lightHabit || '喜阳' }}</el-tag>
            <el-tag size="small" type="info" effect="plain">{{ p.waterHabit || '适中' }}</el-tag>
          </div>
          <div v-if="p.specDesc" class="pc-spec" :title="p.specDesc">{{ p.specDesc }}</div>
          <div class="pc-std-preview" :title="p.wateringStd">{{ p.wateringStd || p.careTips || '-' }}</div>
        </div>

        <div class="pc-foot">
          <span class="pc-care-stat">养护 {{ p.careCount || 0 }} 次</span>
          <div class="pc-actions">
            <el-button link type="primary" size="small" @click="openDetail(p)">档案详情</el-button>
            <el-button link type="primary" size="small" @click="openEditDialog(p)">编辑</el-button>
            <el-popconfirm title="确认删除该苗木档案？" @confirm="removePlant(p.id)">
              <template #reference><el-button link type="danger" size="small">删除</el-button></template>
            </el-popconfirm>
          </div>
        </div>
      </div>
      <el-empty v-if="!loading && !records.length" description="暂无符合条件的苗木档案" style="grid-column: 1 / -1" />
    </div>

    <!-- 清单表格视图 -->
    <div v-else-if="viewStyle === 'table'" class="table-card" v-loading="loading">
      <el-table :data="records" border stripe size="small" row-key="id" @selection-change="onTableSelection">
        <el-table-column type="selection" width="44" />
        <el-table-column prop="code" label="编号" width="84" align="center" />
        <el-table-column label="苗木名称" min-width="165" show-overflow-tooltip>
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)"><strong>{{ row.name }}</strong></el-button>
            <span v-if="row.aliasName" class="sub-alias">({{ row.aliasName }})</span>
          </template>
        </el-table-column>
        <el-table-column prop="category" label="分类" width="125" align="center" />
        <el-table-column label="位置" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ row.zoneName || '-' }}</span>
            <el-tag v-if="hasPlantCoords(row)" size="small" type="success" effect="plain" style="margin-left: 6px">已标图</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="specDesc" label="规格特征" min-width="180" show-overflow-tooltip />
        <el-table-column label="习性" width="140" align="center">
          <template #default="{ row }">{{ row.lightHabit || '-' }} / {{ row.waterHabit || '-' }}</template>
        </el-table-column>
        <el-table-column label="健康状态" width="102" align="center">
          <template #default="{ row }">
            <el-tag :type="healthMeta(row.healthStatus).type" size="small">{{ healthMeta(row.healthStatus).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="累计养护" width="82" align="center">
          <template #default="{ row }">{{ row.careCount || 0 }} 次</template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right" align="center">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openDetail(row)">详情</el-button>
            <el-button link type="primary" size="small" @click="openEditDialog(row)">编辑</el-button>
            <el-popconfirm title="确认删除该苗木档案？" @confirm="removePlant(row.id)">
              <template #reference><el-button link type="danger" size="small">删除</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 苗木地图视图（园区室外图纸聚合展示 + 分类筛选 + 快捷标点） -->
    <div v-else class="map-view-card" v-loading="loading">
      <GreeningMapCanvas
        mode="overview"
        :plans="outdoorPlans"
        :plants="records"
        :blob-urls="blobUrls"
        @open-detail="openDetail"
        @open-edit="openEditDialog"
        @quick-pin="onQuickPinPlant"
      />
    </div>

    <!-- 苗木详情 & 现场养护成长时间轴抽屉 -->
    <el-drawer v-model="detailDrawer.visible" :title="detailDrawer.plant ? `${detailDrawer.plant.name} · 苗木生态档案` : '苗木档案'"
               :size="isMobile ? '100%' : '680px'" destroy-on-close>
      <div v-if="detailDrawer.plant" v-loading="detailDrawer.loading" class="detail-wrap">
        <div class="detail-hero">
          <div class="dh-photos">
            <template v-if="detailPhotos.length">
              <img v-for="(ph, idx) in detailPhotos" :key="idx" :src="blobUrls[ph.fileId]" class="dh-img"
                   alt="苗木实景" @click="openLightbox(blobUrls[ph.fileId])" />
            </template>
            <div v-else class="dh-no-photo">
              <span>{{ catEmoji(detailDrawer.plant.category) }}</span>
              <el-button size="small" type="primary" plain @click="openEditDialog(detailDrawer.plant)">上传实景照</el-button>
            </div>
          </div>
          <div class="dh-info">
            <div class="dh-title-line">
              <h3>{{ detailDrawer.plant.name }}</h3>
              <el-tag :type="healthMeta(detailDrawer.plant.healthStatus).type" effect="dark" size="small">
                {{ healthMeta(detailDrawer.plant.healthStatus).label }}
              </el-tag>
            </div>
            <div class="dh-sub">
              <span>{{ detailDrawer.plant.code }}</span>
              <span v-if="detailDrawer.plant.aliasName">· 别名：{{ detailDrawer.plant.aliasName }}</span>
              <span v-if="detailDrawer.plant.scientificName && detailDrawer.plant.scientificName !== '—'">· <em>{{ detailDrawer.plant.scientificName }}</em></span>
            </div>
            <div class="dh-chips">
              <el-tag size="small" type="success">{{ detailDrawer.plant.category }}</el-tag>
              <el-tag size="small" type="success" effect="plain">{{ detailDrawer.plant.zoneName || '未分区' }}</el-tag>
              <el-tag size="small" effect="plain">光照：{{ detailDrawer.plant.lightHabit || '-' }}</el-tag>
              <el-tag size="small" type="info" effect="plain">需水：{{ detailDrawer.plant.waterHabit || '-' }}</el-tag>
            </div>
            <div v-if="detailDrawer.plant.specDesc" class="dh-meta">规格：{{ detailDrawer.plant.specDesc }} {{ detailDrawer.plant.quantityDesc ? `（${detailDrawer.plant.quantityDesc}${detailDrawer.plant.unit || ''}）` : '' }}</div>
            <div class="dh-meta">最近养护：{{ detailDrawer.plant.lastCareTime || '暂无打卡记录' }} {{ detailDrawer.plant.lastCareBy ? `· ${detailDrawer.plant.lastCareBy}` : '' }}</div>
            <div class="dh-btns">
              <el-button size="small" type="primary" @click="openEditDialog(detailDrawer.plant)">编辑档案</el-button>
              <el-button size="small" type="success" plain @click="genTemplateForSingle(detailDrawer.plant)">生成专属养护模板</el-button>
              <el-button size="small" plain @click="printPlantCard(detailDrawer.plant)">打印苗木标准牌</el-button>
            </div>
          </div>
        </div>

        <div v-if="hasPlantCoords(detailDrawer.plant)" class="detail-map-box">
          <div class="dm-title">📍 室外图纸定位</div>
          <GreeningMapCanvas
            mode="readonly"
            :plans="outdoorPlans"
            :floor-id="detailDrawer.plant.mapFloorId"
            :plan-file-id="detailDrawer.plant.mapPlanFileId"
            :points="parsePlantPoints(detailDrawer.plant)"
            :plant-label="detailDrawer.plant.name"
          />
        </div>

        <div class="std-grid">
          <div class="std-box">
            <div class="std-hd">🔍 识别特征</div>
            <div class="std-bd">{{ detailDrawer.plant.identifyFeature || '暂未填写' }}</div>
          </div>
          <div class="std-box">
            <div class="std-hd">🌱 生长习性</div>
            <div class="std-bd">{{ detailDrawer.plant.growthHabit || '暂未填写' }}</div>
          </div>
          <div class="std-box water">
            <div class="std-hd">💧 浇水标准</div>
            <div class="std-bd">{{ detailDrawer.plant.wateringStd || '暂未填写' }}</div>
          </div>
          <div class="std-box fert">
            <div class="std-hd">🌿 施肥标准</div>
            <div class="std-bd">{{ detailDrawer.plant.fertilizingStd || '暂未填写' }}</div>
          </div>
          <div class="std-box prune">
            <div class="std-hd">✂️ 修剪标准</div>
            <div class="std-bd">{{ detailDrawer.plant.pruningStd || '暂未填写' }}</div>
          </div>
          <div class="std-box pest">
            <div class="std-hd">🐛 病虫害防治</div>
            <div class="std-bd">{{ detailDrawer.plant.pestControlStd || '暂未填写' }}</div>
          </div>
        </div>
        <div v-if="detailDrawer.plant.careTips" class="tips-bar">
          <strong>💡 养护小贴士：</strong>{{ detailDrawer.plant.careTips }}
        </div>

        <!-- 现场养护打卡时间轴 -->
        <div class="timeline-sec">
          <h4>现场养护成长时间轴（{{ detailDrawer.timeline.length }} 条打卡记录）</h4>
          <el-empty v-if="!detailDrawer.timeline.length" description="暂未关联现场拍照养护记录，可在「养护模板」中关联此苗木" :image-size="60" />
          <div v-else class="tl-list">
            <div v-for="log in detailDrawer.timeline" :key="log.itemId" class="tl-item" :class="{ abn: log.result === 'ABNORMAL' }">
              <div class="tl-head">
                <el-tag size="small" type="success" effect="plain">{{ log.careType || '日常养护' }}</el-tag>
                <strong>{{ log.itemName }}</strong>
                <el-tag size="small" :type="log.result === 'ABNORMAL' ? 'danger' : 'success'">
                  {{ log.result === 'ABNORMAL' ? `异常 · ${log.issueCategory || '需处理'}` : '正常' }}
                </el-tag>
                <span class="tl-time">{{ log.capturedTime || log.taskDate }} · {{ log.capturedBy || '-' }}</span>
              </div>
              <div v-if="log.issueDesc" class="tl-issue">{{ log.issueDesc }}</div>
              <div v-if="parsePhotoArr(log.photoUrlsJson).length" class="tl-photos">
                <img v-for="(p, pi) in parsePhotoArr(log.photoUrlsJson)" :key="pi"
                     :src="blobUrls[p.fileId]" class="tl-thumb" alt="养护现场照"
                     @click="openLightbox(blobUrls[p.fileId])" />
              </div>
            </div>
          </div>
        </div>
      </div>
    </el-drawer>

    <!-- 新增/编辑苗木档案弹窗 -->
    <el-dialog v-model="editDlg.visible" :title="editForm.id ? `编辑苗木档案 · ${editForm.name}` : '新增苗木档案'"
               :width="isMobile ? '96vw' : '860px'" top="3vh" destroy-on-close :close-on-click-modal="false">
      <el-form :model="editForm" label-width="96px" size="small">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="苗木名称" required>
              <el-input v-model="editForm.name" placeholder="如：造型罗汉松A / 古桩荔枝" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="俗称 / 别名">
              <el-input v-model="editForm.aliasName" placeholder="选填" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="植物分类" required>
              <el-select v-model="editForm.category" style="width: 100%">
                <el-option v-for="c in CATEGORIES" :key="c" :label="c" :value="c" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="学名 / 拉丁名">
              <el-input v-model="editForm.scientificName" placeholder="选填" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="位置">
              <el-input v-model="editForm.zoneName" placeholder="如：东门入口花坛 / 分区一（乔灌木区）" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="规格特征">
              <el-input v-model="editForm.specDesc" placeholder="如：高度300cm，冠幅250cm" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="室外图纸定位">
              <GreeningMapCanvas
                mode="picker"
                :plans="outdoorPlans"
                v-model:floor-id="editForm.mapFloorId"
                v-model:plan-file-id="editForm.mapPlanFileId"
                v-model:points="editMapPoints"
                :plant-label="editForm.name || '当前苗木'"
              />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="数量 / 面积">
              <el-input v-model="editForm.quantityDesc" placeholder="如：12 / 满铺" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="光照习性">
              <el-select v-model="editForm.lightHabit" style="width: 100%">
                <el-option label="喜阳" value="喜阳" />
                <el-option label="喜光耐半阴" value="喜光耐半阴" />
                <el-option label="半阴" value="半阴" />
                <el-option label="耐阴" value="耐阴" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="需水习性">
              <el-select v-model="editForm.waterHabit" style="width: 100%">
                <el-option label="喜湿" value="喜湿" />
                <el-option label="适中" value="适中" />
                <el-option label="耐旱" value="耐旱" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="健康状态">
              <el-select v-model="editForm.healthStatus" style="width: 100%">
                <el-option label="健康生长" value="HEALTHY" />
                <el-option label="需重点关注" value="ATTENTION" />
                <el-option label="病虫害预警" value="PEST_ALERT" />
                <el-option label="衰弱 / 枯萎" value="WEAK" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="苗木编号">
              <el-input v-model="editForm.code" placeholder="留空自动生成 MM-xxx" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="苗木实景照">
              <div class="photo-uploader-col">
                <div v-if="editPhotos.length" class="photo-uploader-row">
                  <div v-for="(ph, idx) in editPhotos" :key="ph.fileId" class="up-thumb">
                    <img v-if="blobUrls[ph.fileId]" :src="blobUrls[ph.fileId]" alt="" @click="openLightbox(blobUrls[ph.fileId])" />
                    <span v-if="idx === 0" class="cover-badge">封面</span>
                    <button type="button" class="up-del" @click="removeEditPhoto(idx)">×</button>
                  </div>
                </div>
                <div
                  class="photo-dropzone"
                  :class="{ dragover: photoDragOver }"
                  @dragover.prevent="photoDragOver = true"
                  @dragleave.prevent="photoDragOver = false"
                  @drop.prevent="onDropPlantPhotos"
                >
                  <div class="pdz-actions">
                    <el-upload :show-file-list="false" :http-request="uploadPlantPhoto" accept="image/*" multiple>
                      <el-button size="small" type="primary" plain :loading="uploadingPhoto">
                        <el-icon><Plus /></el-icon>拖拽图片到此 / 点击选图
                      </el-button>
                    </el-upload>
                    <el-button size="small" type="success" plain :loading="uploadingPhoto" @click="triggerCameraUpload">
                      <el-icon><Camera /></el-icon>手机拍照上传
                    </el-button>
                    <input
                      ref="cameraInputRef"
                      type="file"
                      accept="image/*"
                      capture="environment"
                      style="display: none"
                      @change="onCameraFilePicked"
                    />
                  </div>
                </div>
              </div>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="识别特征">
              <el-input v-model="editForm.identifyFeature" type="textarea" :rows="2" placeholder="叶形、花色、树姿等特征" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="生长习性">
              <el-input v-model="editForm.growthHabit" type="textarea" :rows="2" placeholder="温湿度、耐寒耐涝特性" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="浇水标准">
              <el-input v-model="editForm.wateringStd" type="textarea" :rows="2" placeholder="浇水频次与控水要点" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="施肥标准">
              <el-input v-model="editForm.fertilizingStd" type="textarea" :rows="2" placeholder="施肥季节、肥种与频次" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="修剪标准">
              <el-input v-model="editForm.pruningStd" type="textarea" :rows="2" placeholder="修剪时机、造型与留芽要求" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="病虫害防治">
              <el-input v-model="editForm.pestControlStd" type="textarea" :rows="2" placeholder="高发病虫害与防治手段" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="养护小贴士">
              <el-input v-model="editForm.careTips" type="textarea" :rows="2" placeholder="防台、防寒、防刺等现场注意事项" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="editDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="editDlg.saving" @click="savePlant">保存苗木档案</el-button>
      </template>
    </el-dialog>

    <!-- 一键智能生成养护模板弹窗 -->
    <el-dialog v-model="genDlg.visible" title="从苗木档案一键生成绿化养护模板" width="560px" destroy-on-close>
      <el-form :model="genForm" label-width="96px" size="small">
        <el-form-item label="已选苗木">
          <el-tag type="success">{{ genForm.plantIds.length }} 种苗木</el-tag>
          <span class="gen-names">{{ selectedPlantNames }}</span>
        </el-form-item>
        <el-form-item label="养护类型" required>
          <el-radio-group v-model="genForm.careType" @change="onGenCareTypeChange">
            <el-radio-button value="浇水">浇水</el-radio-button>
            <el-radio-button value="修剪">修剪</el-radio-button>
            <el-radio-button value="施肥">施肥</el-radio-button>
            <el-radio-button value="病虫害防治">病虫害防治</el-radio-button>
            <el-radio-button value="综合养护">综合养护</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="模板名称" required>
          <el-input v-model="genForm.name" placeholder="如：园区乔灌木日常浇水养护" />
        </el-form-item>
        <el-form-item label="养护频率">
          <el-radio-group v-model="genForm.freqType">
            <el-radio value="DAILY_SLOTS">每日固定时段</el-radio>
            <el-radio value="MONTHLY">每月一次</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="genForm.freqType === 'DAILY_SLOTS'" label="班次时段">
          <el-input v-model="genForm.timeSlots" placeholder="如 08:30 或 08:30,16:30" />
        </el-form-item>
        <el-form-item v-else label="每月几号">
          <el-input-number v-model="genForm.monthDay" :min="1" :max="31" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="genDlg.visible = false">取消</el-button>
        <el-button type="success" :loading="genDlg.saving" @click="submitGenerateTemplate">立即生成养护模板</el-button>
      </template>
    </el-dialog>

    <!-- 照片大图预览 -->
    <el-dialog v-model="lightbox.visible" title="照片预览" width="760px" append-to-body>
      <img v-if="lightbox.url" :src="lightbox.url" style="width: 100%; border-radius: 6px; display: block" alt="苗木照片" />
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Camera, MagicStick, Plus } from '@element-plus/icons-vue'
import { greeningPlantApi } from '@/api/property'
import { fileApi } from '@/api/file'
import { useResponsive } from '@/composables/useResponsive'
import GreeningMapCanvas from './GreeningMapCanvas.vue'

const emit = defineEmits(['template-generated', 'plants-changed'])
const { isMobile } = useResponsive()

const CATEGORIES = ['乔木类', '灌木类', '地被草坪类', '花境与盆栽植物类']
const loading = ref(false)
const records = ref([])
const allRecords = ref([])
const zones = ref([])
const summary = ref({})
const outdoorPlans = ref([])
const viewStyle = ref('grid')
const filter = reactive({ category: '', zoneName: '', healthStatus: '', keyword: '' })
const selectedIds = ref([])
const blobUrls = reactive({})
const editMapPoints = ref([])
const photoDragOver = ref(false)
const cameraInputRef = ref(null)

function parsePlantPoints(plant) {
  if (!plant) return []
  const pts = []
  if (plant.mapPointsJson) {
    try {
      const arr = JSON.parse(plant.mapPointsJson)
      if (Array.isArray(arr)) {
        for (const it of arr) {
          if (it && it.x != null && it.y != null) pts.push({ x: Number(it.x), y: Number(it.y), label: it.label || '' })
        }
      }
    } catch { /* ignore */ }
  }
  if (!pts.length && plant.mapX != null && plant.mapY != null) {
    pts.push({ x: Number(plant.mapX), y: Number(plant.mapY) })
  }
  return pts
}

function hasPlantCoords(plant) {
  return parsePlantPoints(plant).length > 0
}

async function loadOutdoorPlans() {
  try {
    const res = await greeningPlantApi.outdoorPlans()
    outdoorPlans.value = res?.plans || []
  } catch { /* ignore */ }
}

async function onQuickPinPlant({ plant, floorId, planFileId, points }) {
  try {
    await greeningPlantApi.updateLocation(plant.id, {
      mapFloorId: floorId,
      mapPlanFileId: planFileId,
      mapX: points[0]?.x ?? null,
      mapY: points[0]?.y ?? null,
      mapPointsJson: JSON.stringify(points)
    })
    ElMessage.success(`已为「${plant.name}」保存图纸定位（共 ${points.length} 处）`)
    await load()
  } catch { /* handled by interceptor */ }
}

const allCount = computed(() => allRecords.value.length)
const categoryCounts = computed(() => {
  const m = {}
  for (const r of allRecords.value) m[r.category] = (m[r.category] || 0) + 1
  return m
})
const allVisibleSelected = computed(() => records.value.length > 0 && records.value.every((r) => selectedIds.value.includes(r.id)))

function isSelected(id) { return selectedIds.value.includes(id) }
function toggleSelect(id) {
  if (selectedIds.value.includes(id)) {
    selectedIds.value = selectedIds.value.filter((x) => x !== id)
  } else {
    selectedIds.value = [...selectedIds.value, id]
  }
}
function toggleSelectAll() {
  if (allVisibleSelected.value) {
    selectedIds.value = []
  } else {
    selectedIds.value = records.value.map((r) => r.id)
  }
}
function onTableSelection(rows) {
  selectedIds.value = (rows || []).map((r) => r.id)
}

function setCategory(cat) {
  filter.category = cat
  load()
}

function catEmoji(cat) {
  if (cat === '乔木类') return '🌳'
  if (cat === '灌木类') return '🌿'
  if (cat === '地被草坪类') return '🍀'
  return '🌸'
}
function catClass(cat) {
  if (cat === '乔木类') return 'c-tree'
  if (cat === '灌木类') return 'c-shrub'
  if (cat === '地被草坪类') return 'c-lawn'
  return 'c-flower'
}
function healthMeta(st) {
  if (st === 'PEST_ALERT') return { label: '病虫害预警', type: 'danger' }
  if (st === 'WEAK') return { label: '衰弱/枯萎', type: 'danger' }
  if (st === 'ATTENTION') return { label: '需重点关注', type: 'warning' }
  return { label: '健康生长', type: 'success' }
}

function parsePhotoArr(json) {
  if (!json) return []
  try {
    const arr = JSON.parse(json)
    return Array.isArray(arr) ? arr.filter((x) => x && (x.fileId || x.id)).map((x) => ({ fileId: Number(x.fileId || x.id), name: x.name || '' })) : []
  } catch { return [] }
}

async function ensureBlob(fileId) {
  if (!fileId || blobUrls[fileId]) return
  try {
    const res = await fileApi.download(fileId)
    const blob = res?.data instanceof Blob ? res.data : res
    if (blob instanceof Blob) {
      blobUrls[fileId] = URL.createObjectURL(blob)
    }
  } catch { /* ignore */ }
}

function coverUrl(plant) {
  const fid = plant.coverPhotoFileId || parsePhotoArr(plant.photoUrlsJson)[0]?.fileId
  return fid ? blobUrls[fid] : ''
}

async function load() {
  loading.value = true
  try {
    const [fullRes, curRes] = await Promise.all([
      greeningPlantApi.list({}),
      greeningPlantApi.list({
        category: filter.category || undefined,
        zoneName: filter.zoneName || undefined,
        healthStatus: filter.healthStatus || undefined,
        keyword: filter.keyword || undefined
      })
    ])
    allRecords.value = fullRes?.records || []
    summary.value = fullRes?.summary || {}
    zones.value = fullRes?.zones || []
    records.value = curRes?.records || []
    records.value.forEach((p) => {
      const fid = p.coverPhotoFileId || parsePhotoArr(p.photoUrlsJson)[0]?.fileId
      if (fid) ensureBlob(fid)
    })
    emit('plants-changed', allRecords.value)
  } finally {
    loading.value = false
  }
}

// 详情抽屉
const detailDrawer = reactive({ visible: false, loading: false, plant: null, timeline: [] })
const detailPhotos = computed(() => {
  const p = detailDrawer.plant
  if (!p) return []
  const arr = parsePhotoArr(p.photoUrlsJson)
  if (!arr.length && p.coverPhotoFileId) return [{ fileId: p.coverPhotoFileId }]
  return arr
})

async function openDetail(row) {
  detailDrawer.visible = true
  detailDrawer.loading = true
  detailDrawer.plant = row
  detailDrawer.timeline = []
  try {
    const res = await greeningPlantApi.detail(row.id)
    detailDrawer.plant = res?.plant || row
    detailDrawer.timeline = res?.timeline || []
    detailPhotos.value.forEach((ph) => ensureBlob(ph.fileId))
    detailDrawer.timeline.forEach((lg) => parsePhotoArr(lg.photoUrlsJson).forEach((ph) => ensureBlob(ph.fileId)))
  } finally {
    detailDrawer.loading = false
  }
}

// 新增/编辑苗木档案
const editDlg = reactive({ visible: false, saving: false })
const editForm = reactive({})
const editPhotos = ref([])
const uploadingPhoto = ref(false)

function openEditDialog(row) {
  const defaultPl = outdoorPlans.value[0] || null
  if (row) {
    Object.assign(editForm, { ...row })
    if (!editForm.mapPlanFileId && defaultPl) {
      editForm.mapFloorId = defaultPl.floorId
      editForm.mapPlanFileId = defaultPl.fileId
    }
    editMapPoints.value = parsePlantPoints(row)
    editPhotos.value = parsePhotoArr(row.photoUrlsJson)
    if (!editPhotos.value.length && row.coverPhotoFileId) editPhotos.value = [{ fileId: row.coverPhotoFileId }]
    editPhotos.value.forEach((ph) => ensureBlob(ph.fileId))
  } else {
    Object.assign(editForm, {
      id: null, code: '', name: '', aliasName: '', scientificName: '',
      category: filter.category || '灌木类', zoneName: '',
      mapFloorId: defaultPl?.floorId || null,
      mapPlanFileId: defaultPl?.fileId || null,
      mapX: null, mapY: null, mapPointsJson: '[]',
      specDesc: '', quantityDesc: '', unit: '棵',
      lightHabit: '喜阳', waterHabit: '适中', identifyFeature: '', growthHabit: '',
      wateringStd: '', fertilizingStd: '', pruningStd: '', pestControlStd: '', careTips: '',
      healthStatus: 'HEALTHY', sortOrder: 50, status: 1
    })
    editMapPoints.value = []
    editPhotos.value = []
  }
  editDlg.visible = true
}

async function uploadSinglePhotoFile(file) {
  if (!file) return
  if (!String(file.type || '').startsWith('image/')) {
    ElMessage.warning(`「${file.name}」不是图片文件`)
    return
  }
  uploadingPhoto.value = true
  try {
    const fd = new FormData()
    fd.append('file', file)
    fd.append('bizType', 'pm_greening_plant')
    if (editForm.id) fd.append('bizId', editForm.id)
    const sf = await fileApi.upload(fd)
    if (sf?.id) {
      editPhotos.value.push({ fileId: sf.id, name: sf.originalName || file.name })
      await ensureBlob(sf.id)
      ElMessage.success('照片已上传')
    }
  } finally {
    uploadingPhoto.value = false
  }
}

async function uploadPlantPhoto(opt) {
  await uploadSinglePhotoFile(opt.file)
}

async function onDropPlantPhotos(e) {
  photoDragOver.value = false
  const files = Array.from(e.dataTransfer?.files || [])
  for (const f of files) {
    await uploadSinglePhotoFile(f)
  }
}

function triggerCameraUpload() {
  cameraInputRef.value?.click()
}

async function onCameraFilePicked(e) {
  const files = Array.from(e.target?.files || [])
  e.target.value = ''
  for (const f of files) {
    await uploadSinglePhotoFile(f)
  }
}

function removeEditPhoto(idx) {
  editPhotos.value.splice(idx, 1)
}

async function savePlant() {
  if (!editForm.name?.trim()) return ElMessage.warning('请填写苗木名称')
  editDlg.saving = true
  try {
    const pts = editMapPoints.value || []
    const payload = {
      ...editForm,
      mapX: pts[0]?.x ?? null,
      mapY: pts[0]?.y ?? null,
      mapPointsJson: JSON.stringify(pts),
      coverPhotoFileId: editPhotos.value[0]?.fileId || null,
      photoUrlsJson: JSON.stringify(editPhotos.value)
    }
    const saved = await greeningPlantApi.save(payload)
    ElMessage.success('苗木档案已保存')
    editDlg.visible = false
    await load()
    if (detailDrawer.visible && detailDrawer.plant?.id === saved?.id) {
      openDetail(saved)
    }
  } finally {
    editDlg.saving = false
  }
}

async function removePlant(id) {
  await greeningPlantApi.remove(id)
  selectedIds.value = selectedIds.value.filter((x) => x !== id)
  ElMessage.success('已删除')
  await load()
}

// 一键生成养护模板
const genDlg = reactive({ visible: false, saving: false })
const genForm = reactive({ plantIds: [], careType: '浇水', name: '', freqType: 'DAILY_SLOTS', timeSlots: '08:30', monthDay: 1 })
const selectedPlantNames = computed(() => {
  const map = new Map(allRecords.value.map((p) => [p.id, p.name]))
  return genForm.plantIds.map((id) => map.get(id)).filter(Boolean).slice(0, 6).join('、')
    + (genForm.plantIds.length > 6 ? ` 等 ${genForm.plantIds.length} 种` : '')
})

function openGenTemplateDialog() {
  genForm.plantIds = [...selectedIds.value]
  genForm.careType = '浇水'
  genForm.freqType = 'DAILY_SLOTS'
  genForm.timeSlots = '08:30'
  genForm.monthDay = 1
  genForm.name = `园区绿化${genForm.careType}养护计划（${genForm.plantIds.length}种苗木）`
  genDlg.visible = true
}

function genTemplateForSingle(plant) {
  genForm.plantIds = [plant.id]
  genForm.careType = '综合养护'
  genForm.freqType = 'DAILY_SLOTS'
  genForm.timeSlots = '08:30'
  genForm.monthDay = 1
  genForm.name = `${plant.name} · 专项绿化养护`
  genDlg.visible = true
}

function onGenCareTypeChange(ct) {
  if (ct === '施肥' || ct === '修剪') {
    genForm.freqType = 'MONTHLY'
  } else {
    genForm.freqType = 'DAILY_SLOTS'
  }
  genForm.name = `园区绿化${ct}养护计划（${genForm.plantIds.length}种苗木）`
}

async function submitGenerateTemplate() {
  if (!genForm.name?.trim()) return ElMessage.warning('请填写模板名称')
  genDlg.saving = true
  try {
    await greeningPlantApi.generateTemplate({ ...genForm })
    ElMessage.success('已智能生成绿化养护模板，并同步生成今日养护班次！')
    genDlg.visible = false
    selectedIds.value = []
    emit('template-generated')
  } finally {
    genDlg.saving = false
  }
}

// 打印「一树一牌」苗木标准档案牌
function printPlantCard(plant) {
  const win = window.open('', '_blank', 'width=720,height=860')
  if (!win) return ElMessage.warning('请允许浏览器弹出打印窗口')
  const imgUrl = coverUrl(plant)
  win.document.open()
  win.document.write(`<!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8" /><title>${plant.name} - 苗木养护标准牌</title>
  <style>
    body{font-family:"PingFang SC","Microsoft YaHei",sans-serif;padding:28px;color:#143625;background:#fff}
    .card{border:2px solid #166534;border-radius:14px;padding:24px 28px;max-width:620px;margin:0 auto}
    .top{display:flex;justify-content:space-between;align-items:center;border-bottom:2px solid #dcfce7;padding-bottom:12px;margin-bottom:16px}
    .brand{font-size:13px;color:#15803d;font-weight:700;letter-spacing:1px}
    .code{font-size:12px;background:#dcfce7;color:#166534;padding:3px 10px;border-radius:999px;font-weight:700}
    h1{margin:0 0 4px;font-size:26px;color:#052e16}
    .latin{font-style:italic;color:#4b5563;font-size:13px;margin-bottom:12px}
    .hero{display:flex;gap:16px;margin-bottom:14px}
    .hero img{width:150px;height:150px;object-fit:cover;border-radius:10px;border:1px solid #bbf7d0}
    .tags{display:flex;flex-wrap:wrap;gap:6px;margin:8px 0}
    .tag{font-size:12px;padding:3px 9px;border-radius:6px;background:#f0fdf4;border:1px solid #bbf7d0;color:#166534}
    .item{margin:10px 0;font-size:13.5px;line-height:1.65}
    .item strong{color:#15803d}
  </style></head><body><div class="card">
    <div class="top"><span class="brand">DI PARK 数智云仓产业园 · 植物养护标准牌</span><span class="code">${plant.code}</span></div>
    <div class="hero">
      ${imgUrl ? `<img src="${imgUrl}" />` : ''}
      <div>
        <h1>${plant.name}</h1>
        <div class="latin">${plant.scientificName || ''}${plant.aliasName ? ` · 别名：${plant.aliasName}` : ''}</div>
        <div class="tags">
          <span class="tag">${plant.category || ''}</span>
          <span class="tag">${plant.zoneName || '园区绿化带'}</span>
          <span class="tag">光照：${plant.lightHabit || '-'}</span>
          <span class="tag">需水：${plant.waterHabit || '-'}</span>
        </div>
        <div class="item"><strong>规格：</strong>${plant.specDesc || '-'}</div>
      </div>
    </div>
    <div class="item"><strong>💧 浇水标准：</strong>${plant.wateringStd || '-'}</div>
    <div class="item"><strong>🌿 施肥标准：</strong>${plant.fertilizingStd || '-'}</div>
    <div class="item"><strong>✂️ 修剪标准：</strong>${plant.pruningStd || '-'}</div>
    <div class="item"><strong>🐛 病虫害防治：</strong>${plant.pestControlStd || '-'}</div>
    <div class="item"><strong>💡 养护贴士：</strong>${plant.careTips || '-'}</div>
  </div></body></html>`)
  win.document.close()
  setTimeout(() => win.print(), 250)
}

const lightbox = reactive({ visible: false, url: '' })
function openLightbox(url) {
  if (!url) return
  lightbox.url = url
  lightbox.visible = true
}

onMounted(() => {
  load()
  loadOutdoorPlans()
})
onBeforeUnmount(() => {
  Object.values(blobUrls).forEach((u) => { if (u) URL.revokeObjectURL(u) })
})

defineExpose({ reload: load, getAllPlants: () => allRecords.value })
</script>

<style scoped>
.plant-archive { display: flex; flex-direction: column; gap: 12px; }
.plant-kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 10px; }
.pk-card {
  padding: 12px 14px; border-radius: 10px; border: 1px solid var(--el-border-color-lighter);
  background: var(--el-fill-color-blank); display: flex; flex-direction: column; gap: 4px;
}
.pk-card span { font-size: 12px; color: var(--el-text-color-secondary); }
.pk-card strong { font-size: 20px; font-variant-numeric: tabular-nums; }
.pk-card.ok strong { color: #16a34a; }
.pk-card.warn strong { color: #dc2626; }

.cat-strip { display: flex; flex-wrap: wrap; gap: 8px; }
.cat-pill {
  display: inline-flex; align-items: center; gap: 6px; padding: 6px 13px; border-radius: 999px;
  border: 1px solid var(--el-border-color); background: var(--el-fill-color-blank);
  font-size: 13px; cursor: pointer; color: var(--el-text-color-regular); transition: all .15s;
}
.cat-pill:hover { border-color: #16a34a; color: #16a34a; }
.cat-pill.active { background: #16a34a; border-color: #16a34a; color: #fff; font-weight: 600; }
.cat-pill .cnt { font-size: 11px; padding: 1px 6px; border-radius: 999px; background: rgba(0, 0, 0, .08); }
.cat-pill.active .cnt { background: rgba(255, 255, 255, .24); }

.plant-toolbar {
  display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap;
  padding: 10px 14px; border-radius: 10px; border: 1px solid var(--el-border-color-lighter);
  background: var(--el-fill-color-blank);
}
.pt-left, .pt-right { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }

.plant-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); gap: 12px; }
.plant-card {
  border-radius: 12px; border: 1px solid var(--el-border-color-lighter); background: var(--el-fill-color-blank);
  overflow: hidden; display: flex; flex-direction: column; transition: all .18s;
}
.plant-card:hover { transform: translateY(-2px); box-shadow: 0 8px 22px rgba(22, 101, 52, 0.1); border-color: #86efac; }
.plant-card.selected { border-color: #16a34a; box-shadow: 0 0 0 2px rgba(22, 163, 74, 0.22); }
.plant-card.alert { border-color: #fca5a5; }

.pc-cover { position: relative; height: 142px; cursor: pointer; overflow: hidden; background: #f0fdf4; }
.pc-img { width: 100%; height: 100%; object-fit: cover; display: block; }
.pc-placeholder {
  width: 100%; height: 100%; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 4px;
}
.pc-placeholder.c-tree { background: linear-gradient(135deg, #dcfce7, #bbf7d0); color: #166534; }
.pc-placeholder.c-shrub { background: linear-gradient(135deg, #ecfccb, #d9f99d); color: #3f6212; }
.pc-placeholder.c-lawn { background: linear-gradient(135deg, #d1fae5, #a7f3d0); color: #065f46; }
.pc-placeholder.c-flower { background: linear-gradient(135deg, #fef3c7, #fde68a); color: #92400e; }
.pc-icon { font-size: 36px; line-height: 1; }
.pc-ph-cat { font-size: 12px; font-weight: 600; opacity: .85; }
.pc-check { position: absolute; top: 8px; left: 8px; background: rgba(255,255,255,.92); border-radius: 6px; padding: 2px 6px; line-height: 1; }
.pc-health { position: absolute; top: 8px; right: 8px; }
.pc-code { position: absolute; bottom: 8px; left: 8px; font-size: 11px; padding: 2px 7px; border-radius: 4px; background: rgba(15,23,42,.65); color: #fff; font-weight: 600; }

.pc-body { padding: 12px; display: flex; flex-direction: column; gap: 6px; flex: 1; cursor: pointer; }
.pc-title-row { display: flex; align-items: baseline; gap: 6px; min-width: 0; }
.pc-name { font-size: 15px; color: var(--el-text-color-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pc-alias { font-size: 12px; color: var(--el-text-color-secondary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pc-latin { font-size: 11.5px; font-style: italic; color: var(--el-text-color-secondary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pc-tags { display: flex; flex-wrap: wrap; gap: 4px; }
.pc-spec { font-size: 12px; color: var(--el-text-color-regular); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pc-std-preview {
  font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.5;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}

.pc-foot {
  display: flex; align-items: center; justify-content: space-between; padding: 8px 12px;
  border-top: 1px solid var(--el-border-color-extra-light); background: var(--el-fill-color-lighter);
}
.pc-care-stat { font-size: 12px; color: var(--el-text-color-secondary); }
.pc-actions { display: flex; align-items: center; gap: 4px; }
.sub-alias { font-size: 12px; color: var(--el-text-color-secondary); margin-left: 4px; }

.detail-wrap { display: flex; flex-direction: column; gap: 14px; }
.detail-hero { display: flex; gap: 16px; flex-wrap: wrap; padding: 14px; border-radius: 10px; background: #f0fdf4; border: 1px solid #bbf7d0; }
.dh-photos { display: flex; gap: 8px; flex-wrap: wrap; }
.dh-img { width: 124px; height: 124px; object-fit: cover; border-radius: 8px; cursor: pointer; border: 1px solid #86efac; }
.dh-no-photo { width: 124px; height: 124px; border-radius: 8px; background: #dcfce7; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6px; font-size: 28px; }
.dh-info { flex: 1; min-width: 240px; display: flex; flex-direction: column; gap: 6px; }
.dh-title-line { display: flex; align-items: center; gap: 8px; }
.dh-title-line h3 { margin: 0; font-size: 18px; color: #14532d; }
.dh-sub { font-size: 12px; color: #4b5563; display: flex; flex-wrap: wrap; gap: 6px; }
.dh-chips { display: flex; flex-wrap: wrap; gap: 6px; }
.dh-meta { font-size: 12.5px; color: #374151; }
.dh-btns { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 4px; }

.std-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.std-box { padding: 10px 12px; border-radius: 8px; border: 1px solid var(--el-border-color-lighter); background: var(--el-fill-color-blank); }
.std-box.water { border-left: 3px solid #0ea5e9; }
.std-box.fert { border-left: 3px solid #22c55e; }
.std-box.prune { border-left: 3px solid #f59e0b; }
.std-box.pest { border-left: 3px solid #ef4444; }
.std-hd { font-size: 13px; font-weight: 600; margin-bottom: 5px; color: var(--el-text-color-primary); }
.std-bd { font-size: 12.5px; line-height: 1.65; color: var(--el-text-color-regular); }
.tips-bar { padding: 10px 12px; border-radius: 8px; background: #fffbeb; border: 1px solid #fde68a; font-size: 12.5px; line-height: 1.6; color: #78350f; }

.timeline-sec h4 { margin: 4px 0 10px; font-size: 14px; }
.tl-list { display: flex; flex-direction: column; gap: 10px; }
.tl-item { padding: 10px 12px; border-radius: 8px; border: 1px solid var(--el-border-color-lighter); background: var(--el-fill-color-blank); }
.tl-item.abn { border-color: #fca5a5; background: #fef2f2; }
.tl-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; font-size: 13px; }
.tl-time { margin-left: auto; font-size: 12px; color: var(--el-text-color-secondary); }
.tl-issue { margin-top: 6px; font-size: 12.5px; color: #dc2626; }
.tl-photos { display: flex; gap: 8px; flex-wrap: wrap; margin-top: 8px; }
.tl-thumb { width: 68px; height: 68px; object-fit: cover; border-radius: 6px; cursor: pointer; border: 1px solid var(--el-border-color); }

.map-view-card {
  padding: 12px 14px; border-radius: 10px; border: 1px solid var(--el-border-color-lighter);
  background: var(--el-fill-color-blank);
}
.detail-map-box {
  padding: 10px 12px; border-radius: 10px; border: 1px solid var(--el-border-color-lighter);
  background: var(--el-fill-color-blank); display: flex; flex-direction: column; gap: 8px;
}
.dm-title { font-size: 13px; font-weight: 700; color: #166534; }
.photo-uploader-col { width: 100%; display: flex; flex-direction: column; gap: 8px; }
.photo-uploader-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.photo-dropzone {
  width: 100%; padding: 12px 14px; border-radius: 8px;
  border: 1.5px dashed var(--el-border-color-darker);
  background: var(--el-fill-color-lighter);
  transition: all .15s;
}
.photo-dropzone.dragover {
  border-color: #16a34a; background: #f0fdf4;
}
.pdz-actions { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.up-thumb { position: relative; width: 64px; height: 64px; border-radius: 6px; overflow: hidden; border: 1px solid var(--el-border-color); cursor: pointer; }
.up-thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
.cover-badge { position: absolute; bottom: 0; left: 0; right: 0; text-align: center; font-size: 10px; background: rgba(22, 163, 74, .85); color: #fff; }
.up-del { position: absolute; top: 2px; right: 2px; width: 18px; height: 18px; border-radius: 50%; border: none; background: rgba(0,0,0,.6); color: #fff; cursor: pointer; line-height: 16px; padding: 0; }
.gen-names { margin-left: 8px; font-size: 12px; color: var(--el-text-color-secondary); }

@media (max-width: 768px) {
  .std-grid { grid-template-columns: 1fr; }
}
</style>
