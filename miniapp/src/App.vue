<script setup>
import { onLaunch } from '@dcloudio/uni-app'
onLaunch(() => {})
</script>

<style>
/* DIPARK 全民营销小程序 · 宝蓝 + DiPark 青绿 · 毛玻璃视觉体系 V5
 *   primary #1F3FD1（宝蓝：按钮、链接、图标描边，白底对比度约 7.8:1）
 *   brand   #3FB8A4（DiPark 青绿，由 Logo #67B4A6 提亮：进度、高亮、图标填充等点缀，不用作正文）
 *   hero    #0A1440 → #1A2FA8 → #0796C4（深海蓝 → 宝蓝 → 青的大胆渐变）
 *   bg      #F0F1F4 中性灰底 + 固定在背后的蓝/青柔光斑（让毛玻璃有东西可透）
 *   glass   半透明白 + backdrop-filter 模糊；不支持模糊的机型退化为 62% 白，依然清晰可读
 * 旧变量名 --park-blue* 保留为「主色」别名，存量页面无需改动即可换色。 */
/* 数字专用字体：Google Noto Sans Black（SIL OFL 1.1，授权文本见 static/fonts/OFL-NotoSans.txt），
 * 只截取 0-9 . , + - % ¥ 等字符（约 3KB），以 base64 内嵌，不联网加载，iOS / 安卓显示一致。 */
@font-face {
  font-family: "ParkNum";
  font-style: normal;
  font-weight: 700;
  src: url("data:font/ttf;base64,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") format("truetype");
}

page {
  --park-brand: #3fb8a4;
  --park-brand-deep: #1530a8;
  --park-brand-ink: #0a1440;
  --park-ink: #0d1530;
  --park-ink-2: #1c2440;
  --park-blue: #1f3fd1;
  --park-blue-2: #3fb8a4;
  --park-blue-soft: #e8eeff;
  --park-cyan: #2a9d8c;
  --park-green: #1f8a5c;
  --park-green-soft: #eaf6ef;
  --park-gold: #b7791f;
  --park-gold-soft: #fbf6ea;
  --park-red: #d14343;
  --park-red-soft: #fcf1f1;
  --park-bg: #f0f1f4;
  --park-bg-top: #f0f1f4;
  --park-card: #ffffff;
  --park-line: #e3e6ec;
  --park-line-strong: #d3d8e0;
  --park-text: #0d1530;
  --park-text-2: #334155;
  --park-muted: #64748b;
  --park-subtle: #94a3b8;
  --glass-bg: rgba(255, 255, 255, 0.62);
  --glass-bg-strong: rgba(255, 255, 255, 0.78);
  --glass-border: rgba(255, 255, 255, 0.85);
  --glass-blur: blur(20px) saturate(180%);
  --glass-shadow: 0 8rpx 32rpx rgba(13, 21, 48, 0.07), inset 0 1rpx 0 rgba(255, 255, 255, 0.9);
  --ico-tile: linear-gradient(135deg, #e3e9ff 0%, #d6f3ec 100%);
  --font-display: "ParkNum", "Roboto", "Helvetica Neue", sans-serif;
  --hero-bg: linear-gradient(135deg, #2b55e6 0%, #3d7bfa 58%, #3f8ef5 100%);
  --radius-card: 20rpx;
  --radius-ctl: 16rpx;
  background: var(--park-bg);
  color: var(--park-text);
  font-size: 28rpx;
  font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "PingFang SC", "Helvetica Neue", sans-serif;
  -webkit-font-smoothing: antialiased;
}

view, text, button, input, textarea, picker, scroll-view { box-sizing: border-box; }
button::after { border: 0; }
button { font-family: inherit; }

.page-wrap, .entry-page {
  min-height: 100vh;
  /* 中性灰底 + 沿页面分布的蓝/青柔光斑：灰底保持干净，毛玻璃卡片透出一点色彩。
   * 直接画在容器背景里（不用 fixed/负 z-index），微信各内核都能稳定显示。 */
  background:
    radial-gradient(circle 440rpx at 110% 520rpx, rgba(79, 193, 174, 0.34), rgba(79, 193, 174, 0)),
    radial-gradient(circle 480rpx at -12% 980rpx, rgba(31, 63, 209, 0.26), rgba(31, 63, 209, 0)),
    radial-gradient(circle 420rpx at 112% 1480rpx, rgba(79, 70, 229, 0.18), rgba(79, 70, 229, 0)),
    radial-gradient(circle 440rpx at -8% 2000rpx, rgba(79, 193, 174, 0.22), rgba(79, 193, 174, 0)),
    var(--park-bg);
  background-repeat: no-repeat;
}
.page-wrap { padding: 16rpx 0 48rpx; }

/* 毛玻璃卡片：半透明白 + 背景模糊 + 顶部高光描边 */
.card {
  position: relative;
  margin: 20rpx 24rpx;
  padding: 28rpx;
  overflow: hidden;
  background: var(--glass-bg);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  border: 1rpx solid var(--glass-border);
  border-radius: var(--radius-card);
  box-shadow: var(--glass-shadow);
}

/* 数据主卡 */
.hero-card {
  margin-top: 12rpx;
  padding: 32rpx 30rpx 28rpx;
  color: #ffffff;
  border: 0;
  border-radius: 28rpx;
  background: var(--hero-bg);
  box-shadow: 0 10rpx 26rpx rgba(61, 123, 250, 0.22);
}
.hero-card::before { display: none; }
.hero-card view, .hero-card text, .hero-card button { position: relative; z-index: 1; }
/* 顶部大卡：借鉴海报排版（左上标签 → 大数字 → 进度条 → 三列副指标，右侧一个出血的品牌字形），
 * 但力度收敛——直立数字、柔和渐变底、字形压到很淡只做背景纹理，不抢数字。 */
.hero-mark {
  position: absolute;
  top: 28rpx;
  right: -80rpx;
  z-index: 0;
  width: 400rpx;
  height: 306rpx;
  opacity: 0.16;
  pointer-events: none;
}
.hero-tag {
  display: inline-block;
  padding: 6rpx 18rpx;
  border-radius: 10rpx;
  background: rgba(255, 255, 255, 0.16);
}
.hero-tag text {
  color: rgba(255, 255, 255, 0.92);
  font-size: 22rpx;
  font-weight: 600;
  letter-spacing: 1rpx;
}
.eyebrow { color: #8fe0d1; font-size: 20rpx; font-weight: 600; letter-spacing: 2.5rpx; }
.hero-title { margin-top: 8rpx; font-size: 40rpx; font-weight: 700; letter-spacing: -0.5rpx; }
.hero-subtitle { margin-top: 6rpx; color: rgba(255, 255, 255, 0.68); font-size: 23rpx; line-height: 1.5; }
.hero-number {
  margin: 16rpx 0 16rpx;
  font-family: var(--font-display);
  font-size: 100rpx;
  font-weight: 700;
  letter-spacing: -1rpx;
  font-variant-numeric: tabular-nums;
  line-height: 0.95;
}
.hero-label { color: rgba(255, 255, 255, 0.68); font-size: 22rpx; }
.hero-meta { display: flex; gap: 12rpx; flex-wrap: wrap; }
.hero-meta-item {
  padding: 8rpx 16rpx;
  color: rgba(255, 255, 255, 0.88);
  border: 1rpx solid rgba(255, 255, 255, 0.14);
  border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.08);
  font-size: 22rpx;
  font-variant-numeric: tabular-nums;
}

.title, .section-title { color: var(--park-text); font-size: 30rpx; font-weight: 700; letter-spacing: -0.3rpx; }
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 28rpx 28rpx 12rpx;
}
.section-head .section-title { font-size: 28rpx; color: var(--park-text-2); }
.section-link { color: var(--park-blue); font-size: 24rpx; font-weight: 500; }
.muted { color: var(--park-muted); font-size: 24rpx; line-height: 1.55; }
.caption { color: var(--park-muted); font-size: 22rpx; line-height: 1.45; }

.row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
  min-height: 84rpx;
  padding: 18rpx 0;
  border-bottom: 1rpx solid var(--park-line);
}
.row:last-child { border-bottom: 0; }
.money { color: var(--park-ink); font-weight: 700; font-variant-numeric: tabular-nums; }
.tabular { font-variant-numeric: tabular-nums; }

/* 按钮体系 */
.btn {
  min-height: 86rpx;
  margin: 18rpx 0 0;
  padding: 0 28rpx;
  color: #ffffff;
  border-radius: var(--radius-ctl);
  background: linear-gradient(135deg, #2b55e6 0%, #3f8ef5 100%);
  box-shadow: 0 8rpx 20rpx rgba(61, 123, 250, 0.26);
  font-size: 28rpx;
  font-weight: 600;
  line-height: 86rpx;
}
.btn + .btn { margin-top: 14rpx; }
/* 直接放在页面上的按钮（我的团队、邀请等）与卡片同宽，不贴屏幕边 */
.page-wrap > .btn { width: calc(100% - 48rpx); margin-left: 24rpx; margin-right: 24rpx; }
.btn.secondary {
  color: var(--park-blue);
  border: 1rpx solid rgba(31, 63, 209, 0.2);
  background: var(--park-blue-soft);
  box-shadow: none;
}
.btn.ghost {
  color: var(--park-text-2);
  border: 1rpx solid var(--park-line-strong);
  background: #ffffff;
  box-shadow: none;
}
.btn[disabled] { opacity: 0.45; box-shadow: none; }

/* 胶囊标签 */
.tag {
  display: inline-flex;
  align-items: center;
  min-height: 40rpx;
  padding: 0 14rpx;
  color: var(--park-blue);
  border-radius: 999rpx;
  background: var(--park-blue-soft);
  font-size: 21rpx;
  font-weight: 600;
  line-height: 40rpx;
  white-space: nowrap;
}
.tag.warn { color: #8a5a12; background: var(--park-gold-soft); }
.tag.ok { color: #17704a; background: var(--park-green-soft); }
.tag.danger { color: #b03535; background: var(--park-red-soft); }
.tag.neutral { color: var(--park-muted); background: #eef2f7; }

/* 表单输入 */
.input {
  width: 100%;
  min-height: 84rpx;
  margin: 12rpx 0;
  padding: 0 22rpx;
  color: var(--park-text);
  border: 1rpx solid var(--park-line-strong);
  border-radius: var(--radius-ctl);
  background: rgba(255, 255, 255, 0.7);
  font-size: 27rpx;
  line-height: 84rpx;
}
textarea.input { min-height: 148rpx; padding-top: 20rpx; line-height: 1.5; }
.input:focus { border-color: var(--park-blue); background: #ffffff; }

/* 统计与栅格 */
.grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16rpx; margin: 0 24rpx; }
.stat {
  position: relative;
  min-height: 132rpx;
  padding: 22rpx 24rpx;
  overflow: hidden;
  background: var(--glass-bg);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  border: 1rpx solid var(--glass-border);
  border-radius: 20rpx;
  box-shadow: var(--glass-shadow);
}
.stat .v {
  margin-top: 10rpx;
  color: var(--park-ink);
  font-size: 40rpx;
  font-weight: 700;
  letter-spacing: -0.5rpx;
  font-variant-numeric: tabular-nums;
}

.quick-card {
  display: flex;
  align-items: center;
  gap: 16rpx;
  min-height: 100rpx;
  padding: 18rpx 20rpx;
  background: var(--glass-bg);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  border: 1rpx solid var(--glass-border);
  border-radius: 20rpx;
  box-shadow: var(--glass-shadow);
}
.quick-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 56rpx;
  height: 56rpx;
  flex: 0 0 56rpx;
  color: var(--park-blue);
  border-radius: 16rpx;
  background: var(--park-blue-soft);
  font-size: 24rpx;
  font-weight: 700;
}
.quick-title { color: var(--park-text); font-size: 26rpx; font-weight: 600; }
.quick-desc { margin-top: 4rpx; color: var(--park-muted); font-size: 21rpx; }

.list-empty { padding: 40rpx 12rpx; color: var(--park-muted); text-align: center; font-size: 25rpx; }
.form-note {
  padding: 16rpx 20rpx;
  color: var(--park-text-2);
  border-left: 6rpx solid var(--park-brand);
  border-radius: 12rpx;
  background: var(--park-blue-soft);
  font-size: 23rpx;
  line-height: 1.55;
}
.brand-mark {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 72rpx;
  height: 72rpx;
  color: #ffffff;
  border-radius: 20rpx;
  background: linear-gradient(145deg, #3fb8a4, #1f3fd1);
  box-shadow: 0 8rpx 18rpx rgba(31, 63, 209, 0.22);
  font-size: 32rpx;
  font-weight: 800;
}

/* 通用分段控件 */
.seg-control {
  display: flex;
  gap: 6rpx;
  padding: 6rpx;
  border-radius: 16rpx;
  background: rgba(13, 21, 48, 0.06);
}
.seg-item {
  flex: 1;
  min-height: 64rpx;
  margin: 0;
  padding: 0 16rpx;
  color: var(--park-muted);
  border-radius: 12rpx;
  background: transparent;
  font-size: 25rpx;
  font-weight: 500;
  line-height: 64rpx;
  text-align: center;
}
.seg-item.active {
  color: var(--park-ink);
  background: #ffffff;
  font-weight: 700;
  box-shadow: 0 2rpx 8rpx rgba(13, 21, 48, 0.08);
}

.pressable { transition: opacity 0.14s ease, transform 0.14s ease; }
.pressable:active { opacity: 0.78; transform: scale(0.985); }
.uni-page-head { color: var(--park-text) !important; background: var(--park-bg) !important; }
</style>
