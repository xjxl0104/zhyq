import test from 'node:test'
import { fileURLToPath } from 'node:url'
import { checkMarketingCopy } from './marketing-copy.mjs'

test('附件七覆盖小程序页面、组件、脚本及菜单', () => {
  checkMarketingCopy(fileURLToPath(new URL('../src/', import.meta.url)))
})
