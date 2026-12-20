package com.zhyq.park.building.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zhyq.park.building.entity.Floor;
import com.zhyq.park.building.entity.Room;
import com.zhyq.park.building.mapper.FloorMapper;
import com.zhyq.park.building.mapper.RoomMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.space.service.SpaceSyncService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Tag(name = "建筑管理-房源")
@RestController
@RequestMapping("/building/room")
@RequiredArgsConstructor
public class RoomController {

    private static final int STATUS_VACANT = 1;   // 可租
    private static final int STATUS_RENTED = 5;   // 在租

    private final RoomMapper roomMapper;
    private final FloorMapper floorMapper;
    private final SpaceSyncService spaceSyncService;

    @Operation(summary = "分页查询房源")
    @GetMapping("/page")
    public Result<PageResult<Room>> page(@RequestParam(defaultValue = "1") int pageNo,
                                         @RequestParam(defaultValue = "10") int pageSize,
                                         @RequestParam(required = false) Long projectId,
                                         @RequestParam(required = false) Long buildingId,
                                         @RequestParam(required = false) Integer status,
                                         @RequestParam(required = false) String roomNo) {
        LambdaQueryWrapper<Room> qw = new LambdaQueryWrapper<>();
        qw.eq(projectId != null, Room::getProjectId, projectId)
          .eq(buildingId != null, Room::getBuildingId, buildingId)
          .eq(status != null, Room::getStatus, status)
          .like(StringUtils.hasText(roomNo), Room::getRoomNo, roomNo)
          .orderByDesc(Room::getId);
        IPage<Room> p = roomMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return Result.ok(PageResult.of(p.getTotal(), p.getRecords()));
    }

    @Operation(summary = "房源详情")
    @GetMapping("/{id}")
    public Result<Room> get(@PathVariable Long id) {
        return Result.ok(roomMapper.selectById(id));
    }

    @Operation(summary = "新增房源")
    @PostMapping
    public Result<Long> add(@RequestBody Room room) {
        fillLocation(room);
        if (!StringUtils.hasText(room.getRoomNo())) {
            throw new BizException("请输入房号");
        }
        // 页面已不再录入房间编码;库字段非空,沿用房号填充,电表等处按编码展示不受影响
        if (!StringUtils.hasText(room.getCode())) {
            room.setCode(room.getRoomNo().trim());
        }
        // 未填建筑面积时默认与计租面积保持一致，避免历史统计口径出现 0
        if (room.getRentArea() != null && (room.getBuildArea() == null || room.getBuildArea().compareTo(BigDecimal.ZERO) == 0)) {
            room.setBuildArea(room.getRentArea());
        }
        roomMapper.insert(room);
        try { spaceSyncService.sync("room", room.getId()); } catch (Exception e) { log.warn("space sync fail room {}", room.getId(), e); }
        return Result.ok(room.getId());
    }

    @Operation(summary = "修改房源")
    @PutMapping
    public Result<Void> update(@RequestBody Room room) {
        if (room.getFloorId() != null) {
            fillLocation(room);
        }
        if (!StringUtils.hasText(room.getCode())) {
            room.setCode(null); // 空值不覆盖原编码
        }
        if (room.getRentArea() != null && (room.getBuildArea() == null || room.getBuildArea().compareTo(BigDecimal.ZERO) == 0)) {
            room.setBuildArea(room.getRentArea());
        }
        roomMapper.updateById(room);
        try { spaceSyncService.sync("room", room.getId()); } catch (Exception e) { log.warn("space sync fail room {}", room.getId(), e); }
        return Result.ok();
    }

    /** 楼宇/项目以楼层为准回填,避免前端传错或漏传导致 NOT NULL 报错 */
    private void fillLocation(Room room) {
        if (room.getFloorId() == null) {
            throw new BizException("请选择所属楼层");
        }
        Floor floor = floorMapper.selectById(room.getFloorId());
        if (floor == null) {
            throw new BizException("所选楼层不存在或已删除");
        }
        room.setBuildingId(floor.getBuildingId());
        room.setProjectId(floor.getProjectId());
    }

    @Operation(summary = "删除房源")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        roomMapper.deleteById(id);
        try { spaceSyncService.remove("room", id); } catch (Exception e) { log.warn("space remove fail room {}", id, e); }
        return Result.ok();
    }

    @Operation(summary = "按楼宇/项目/楼层查询全部房源(用于租客关联等下拉)")
    @GetMapping("/list")
    public Result<List<Room>> list(@RequestParam(required = false) Long floorId,
                                   @RequestParam(required = false) Long buildingId,
                                   @RequestParam(required = false) Long projectId) {
        LambdaQueryWrapper<Room> qw = new LambdaQueryWrapper<>();
        qw.eq(floorId != null, Room::getFloorId, floorId)
          .eq(buildingId != null, Room::getBuildingId, buildingId)
          .eq(projectId != null, Room::getProjectId, projectId)
          .orderByAsc(Room::getRoomNo);
        return Result.ok(roomMapper.selectList(qw));
    }

    @Operation(summary = "房源统计(租控看板，严格按当前项目/楼宇及计租面积口径实时汇总)")
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats(@RequestParam(required = false) Long projectId,
                                             @RequestParam(required = false) Long buildingId) {
        LambdaQueryWrapper<Room> qw = new LambdaQueryWrapper<>();
        qw.eq(projectId != null, Room::getProjectId, projectId)
          .eq(buildingId != null, Room::getBuildingId, buildingId);
        List<Room> rooms = roomMapper.selectList(qw);

        int totalRoom = rooms.size();
        int rentedCount = 0;
        int vacantCount = 0;
        BigDecimal manageArea = BigDecimal.ZERO;   // 计租总面积 = sum(rentArea, 缺失时回退 buildArea)
        BigDecimal rentArea = BigDecimal.ZERO;     // 在租面积 (status=5)
        BigDecimal vacantArea = BigDecimal.ZERO;   // 待租面积 (status=1)

        for (Room r : rooms) {
            BigDecimal area = effectiveRentArea(r);
            manageArea = manageArea.add(area);
            Integer st = r.getStatus();
            if (st != null && st == STATUS_RENTED) {
                rentedCount++;
                rentArea = rentArea.add(area);
            } else if (st != null && st == STATUS_VACANT) {
                vacantCount++;
                vacantArea = vacantArea.add(area);
            }
        }

        // 出租率 = 在租计租面积 / 计租总面积（若总面积为 0 则按 在租房源数 / 总房源数），保留 1 位小数
        BigDecimal rentRate = BigDecimal.ZERO;
        if (manageArea.compareTo(BigDecimal.ZERO) > 0) {
            rentRate = rentArea.multiply(BigDecimal.valueOf(100))
                    .divide(manageArea, 1, RoundingMode.HALF_UP);
        } else if (totalRoom > 0) {
            rentRate = BigDecimal.valueOf(rentedCount).multiply(BigDecimal.valueOf(100))
                    .divide(BigDecimal.valueOf(totalRoom), 1, RoundingMode.HALF_UP);
        }

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("rentedCount", rentedCount);
        stats.put("vacantCount", vacantCount);
        stats.put("totalRoom", totalRoom);
        stats.put("manageArea", manageArea.setScale(2, RoundingMode.HALF_UP));
        stats.put("rentArea", rentArea.setScale(2, RoundingMode.HALF_UP));
        stats.put("vacantArea", vacantArea.setScale(2, RoundingMode.HALF_UP));
        stats.put("rentRate", rentRate);
        return Result.ok(stats);
    }

    static BigDecimal effectiveRentArea(Room r) {
        if (r == null) return BigDecimal.ZERO;
        if (r.getRentArea() != null && r.getRentArea().compareTo(BigDecimal.ZERO) > 0) {
            return r.getRentArea();
        }
        return r.getBuildArea() != null ? r.getBuildArea() : BigDecimal.ZERO;
    }
}
