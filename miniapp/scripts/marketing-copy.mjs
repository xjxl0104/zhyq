import fs from 'node:fs'
import path from 'node:path'

export function checkMarketingCopy(root) {
  const hits = []
  const files = fs.readdirSync(root, { recursive: true })
    .filter(file => !file.includes('__tests__') && /[.](vue|[cm]?[jt]s|json|wxml)$/.test(file))
  for (const file of files) {
    const lines = fs.readFileSync(path.join(root, file), 'utf8').split('\n')
    lines.forEach((line, i) => {
      const match = line.match(/分销|合伙人|我的下级|佣金|提现|邀请赚钱|园区伙伴|银牌|金牌|钻石|团队长|盟主|上线|下线|师恩奖|推客|裂变|拉人头|躺赚|世袭/)
      if (match) hits.push(file + ':' + (i + 1) + ' ' + match[0])
    })
  }
  if (!files.length) throw new Error('未找到待检查文件 ' + root)
  if (hits.length) throw new Error('附件七用词检查未通过\n' + hits.join('\n'))
}
