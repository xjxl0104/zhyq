<script setup>
import { onLaunch } from '@dcloudio/uni-app'
onLaunch(() => {})
</script>

<style>
/* DIPARK 全民营销小程序 · 现代清爽商务可视化视觉体系 V1 */
page {
  --park-ink: #0f172a;
  --park-ink-2: #1e293b;
  --park-blue: #2563eb;
  --park-blue-2: #3b82f6;
  --park-blue-soft: #eff6ff;
  --park-cyan: #0891b2;
  --park-green: #059669;
  --park-green-soft: #ecfdf5;
  --park-gold: #d97706;
  --park-gold-soft: #fffbeb;
  --park-red: #dc2626;
  --park-red-soft: #fef2f2;
  --park-bg: #f4f6f9;
  --park-card: #ffffff;
  --park-line: #e9eef5;
  --park-line-strong: #d8e1ee;
  --park-text: #0f172a;
  --park-text-2: #334155;
  --park-muted: #64748b;
  --park-subtle: #94a3b8;
  --radius-card: 24rpx;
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

.page-wrap { min-height: 100vh; padding: 16rpx 0 48rpx; }

/* 极简微边框卡片：去冗余光晕，增强内容呼吸感 */
.card {
  position: relative;
  margin: 20rpx 24rpx;
  padding: 28rpx;
  overflow: hidden;
  background: var(--park-card);
  border: 1rpx solid var(--park-line);
  border-radius: var(--radius-card);
  box-shadow: 0 4rpx 18rpx rgba(15, 23, 42, 0.035);
}

/* 深墨蓝数据主卡 */
.hero-card {
  margin-top: 12rpx;
  padding: 32rpx 30rpx 28rpx;
  color: #ffffff;
  border: 0;
  background: linear-gradient(145deg, #0f172a 0%, #172554 58%, #1e3a8a 100%);
  box-shadow: 0 14rpx 36rpx rgba(15, 23, 42, 0.16);
}
.hero-card::before {
  position: absolute;
  top: -80rpx;
  right: -60rpx;
  width: 260rpx;
  height: 260rpx;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(59, 130, 246, 0.28), rgba(59, 130, 246, 0) 70%);
  pointer-events: none;
  content: '';
}
.hero-card view, .hero-card text, .hero-card button { position: relative; z-index: 1; }

.eyebrow { color: #7dd3fc; font-size: 20rpx; font-weight: 600; letter-spacing: 2.5rpx; }
.hero-title { margin-top: 8rpx; font-size: 40rpx; font-weight: 700; letter-spacing: -0.5rpx; }
.hero-subtitle { margin-top: 6rpx; color: rgba(255, 255, 255, 0.68); font-size: 23rpx; line-height: 1.5; }
.hero-number {
  margin: 14rpx 0 16rpx;
  font-size: 64rpx;
  font-weight: 700;
  letter-spacing: -1.5rpx;
  font-variant-numeric: tabular-nums;
  line-height: 1.1;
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
  background: var(--park-blue);
  box-shadow: 0 8rpx 18rpx rgba(37, 99, 235, 0.2);
  font-size: 28rpx;
  font-weight: 600;
  line-height: 86rpx;
}
.btn + .btn { margin-top: 14rpx; }
.btn.secondary {
  color: var(--park-blue);
  border: 1rpx solid rgba(37, 99, 235, 0.22);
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
.tag.warn { color: #b45309; background: var(--park-gold-soft); }
.tag.ok { color: #047857; background: var(--park-green-soft); }
.tag.danger { color: #b91c1c; background: var(--park-red-soft); }
.tag.neutral { color: var(--park-muted); background: #f1f5f9; }

/* 表单输入 */
.input {
  width: 100%;
  min-height: 84rpx;
  margin: 12rpx 0;
  padding: 0 22rpx;
  color: var(--park-text);
  border: 1rpx solid var(--park-line-strong);
  border-radius: var(--radius-ctl);
  background: #f8fafc;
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
  border: 1rpx solid var(--park-line);
  border-radius: 20rpx;
  background: var(--park-card);
  box-shadow: 0 4rpx 14rpx rgba(15, 23, 42, 0.03);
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
  border: 1rpx solid var(--park-line);
  border-radius: 20rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 14rpx rgba(15, 23, 42, 0.03);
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
  color: #334155;
  border-left: 6rpx solid var(--park-blue);
  border-radius: 12rpx;
  background: #f1f5f9;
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
  background: linear-gradient(145deg, #3b82f6, #1d4ed8);
  box-shadow: 0 10rpx 22rpx rgba(37, 99, 235, 0.25);
  font-size: 32rpx;
  font-weight: 800;
}

/* 通用分段控件 */
.seg-control {
  display: flex;
  gap: 6rpx;
  padding: 6rpx;
  border-radius: 16rpx;
  background: #e8eef6;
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
  box-shadow: 0 3rpx 10rpx rgba(15, 23, 42, 0.08);
}

.pressable { transition: opacity 0.14s ease, transform 0.14s ease; }
.pressable:active { opacity: 0.78; transform: scale(0.985); }
.uni-page-head { color: var(--park-text) !important; background: var(--park-bg) !important; }
</style>
