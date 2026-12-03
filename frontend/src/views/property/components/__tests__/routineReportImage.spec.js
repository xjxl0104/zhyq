import { describe, expect, it } from 'vitest'
import { buildReportImageFilename, buildReportImageHtml } from '../routineReportImage'

describe('routineReportImage', () => {
  it('renders clean large-photo card layout with issues and sign roles', () => {
    const html = buildReportImageHtml(
      {
        reportNo: 'RPT-PATROL-20261203-01',
        reportDate: '2026-12-03',
        title: 'DI PARK安防巡更报告',
        templateName: '标准巡检日报模板',
        creatorName: '管理员',
        remark: '白班巡更',
        snapshot: {
          generatedAt: '2026-12-03 16:00:00',
          template: {
            orgName: '园区物业服务中心',
            projectName: 'DI PARK 数智云仓产业园',
            includeSummary: true,
            includeIssues: true,
            includePhotos: true,
            signRoles: ['巡检人', '复核人']
          },
          summary: {
            taskCount: 1,
            completedCount: 1,
            completionRate: 100,
            checkedItems: 2,
            totalItems: 2,
            issueCount: 1
          },
          issues: [
            {
              slotLabel: '10:00 班次',
              templateName: '各楼层防火门状态',
              itemName: '2层防火门',
              issueCategory: '消防通道占用',
              issueDesc: '门口有纸箱堆放',
              inspectorName: '刘钰海',
              workOrderCode: 'WO-001'
            }
          ],
          tasks: [
            {
              id: 1,
              slotLabel: '10:00 班次',
              templateName: '各楼层防火门状态',
              area: '2-7楼楼梯间',
              inspectorName: '刘钰海',
              status: 'COMPLETED',
              completedItems: 2,
              totalItems: 2,
              items: [
                {
                  seqNo: 1,
                  itemName: '2层防火门',
                  areaPoint: '2楼东侧',
                  checked: true,
                  result: 'ABNORMAL',
                  issueCategory: '消防通道占用',
                  issueDesc: '门口有纸箱堆放',
                  capturedBy: '刘钰海',
                  capturedTime: '2026-12-03 10:12:00',
                  photos: [{ fileId: 10 }]
                },
                {
                  seqNo: 2,
                  itemName: '3层防火门',
                  areaPoint: '3楼东侧',
                  checked: true,
                  result: 'NORMAL',
                  capturedBy: '刘钰海',
                  capturedTime: '2026-12-03 10:15:00',
                  photos: [{ fileId: 11 }, { fileId: 12 }]
                }
              ]
            }
          ]
        }
      },
      {
        10: 'data:image/png;base64,AAA',
        11: 'data:image/png;base64,BBB',
        12: 'data:image/png;base64,CCC'
      }
    )

    expect(html).toContain('DI PARK安防巡更报告')
    expect(html).toContain('ri-photo-grid single')
    expect(html).toContain('ri-photo-grid multi')
    expect(html).toContain('data:image/png;base64,AAA')
    expect(html).toContain('消防通道占用')
    expect(html).toContain('复核人签字：')
  })

  it('builds safe png filename from report metadata', () => {
    const name = buildReportImageFilename({
      reportDate: '2026-12-03',
      title: '安防巡更 / 白班报告',
      reportNo: 'RPT-001'
    })
    expect(name).toBe('2026-12-03_安防巡更_白班报告_RPT-001.png')
  })
})
