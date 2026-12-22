package com.zhyq.park.iot.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.iot.entity.Vendor;
import com.zhyq.park.iot.hikvision.HikvisionArtemisClient;
import com.zhyq.park.iot.mapper.VendorMapper;
import com.zhyq.park.receivable.service.FieldEncryptionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "智慧物联-厂商配置")
@RestController
@RequestMapping("/iot/vendor")
@RequiredArgsConstructor
public class VendorController {

    private static final String MASKED_PLACEHOLDER = "********";

    private final VendorMapper vendorMapper;
    private final FieldEncryptionService fieldEncryptionService;
    private final HikvisionArtemisClient hikvisionArtemisClient;

    @Operation(summary = "分页查询厂商")
    @GetMapping("/page")
    public Result<PageResult<Vendor>> page(@RequestParam(defaultValue = "1") int pageNo,
                                           @RequestParam(defaultValue = "10") int pageSize,
                                           @RequestParam(required = false) String name,
                                           @RequestParam(required = false) Integer status) {
        LambdaQueryWrapper<Vendor> qw = new LambdaQueryWrapper<>();
        qw.like(StringUtils.hasText(name), Vendor::getName, name)
          .eq(status != null, Vendor::getStatus, status)
          .orderByDesc(Vendor::getId);
        IPage<Vendor> p = vendorMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        List<Vendor> safeRecords = p.getRecords().stream().map(this::maskVendor).toList();
        return Result.ok(PageResult.of(p.getTotal(), safeRecords));
    }

    @Operation(summary = "厂商详情")
    @GetMapping("/{id}")
    public Result<Vendor> get(@PathVariable Long id) {
        return Result.ok(maskVendor(vendorMapper.selectById(id)));
    }

    @Operation(summary = "新增厂商")
    @PostMapping
    public Result<Long> add(@RequestBody Vendor vendor) {
        prepareSecretForSave(vendor, null);
        vendorMapper.insert(vendor);
        return Result.ok(vendor.getId());
    }

    @Operation(summary = "修改厂商")
    @PutMapping
    public Result<Void> update(@RequestBody Vendor vendor) {
        Vendor existing = vendor.getId() == null ? null : vendorMapper.selectById(vendor.getId());
        prepareSecretForSave(vendor, existing);
        vendorMapper.updateById(vendor);
        return Result.ok();
    }

    @Operation(summary = "删除厂商")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        vendorMapper.deleteById(id);
        return Result.ok();
    }

    @Operation(summary = "连通测试（海康走真实 OpenAPI 探活）")
    @PostMapping("/{id}/test")
    public Result<String> test(@PathVariable Long id) {
        Vendor vendor = vendorMapper.selectById(id);
        if (vendor == null) {
            throw new BizException("厂商配置不存在");
        }
        if (vendor.getStatus() == null || vendor.getStatus() != 1) {
            throw new BizException("厂商平台已停用");
        }
        if (HikvisionArtemisClient.isHikvisionVendor(vendor)) {
            return Result.ok(hikvisionArtemisClient.testVendorConnection(vendor));
        }
        return Result.ok("连接成功(模拟)");
    }

    private void prepareSecretForSave(Vendor incoming, Vendor existing) {
        String rawSecret = incoming.getAppSecret();
        // 编辑时前端回传空值或脱敏占位符，保持库中原有密文不变
        if (!StringUtils.hasText(rawSecret) || MASKED_PLACEHOLDER.equals(rawSecret) || rawSecret.contains("****")) {
            if (existing != null) {
                incoming.setAppSecret(existing.getAppSecret());
            }
            return;
        }
        if (rawSecret.startsWith("v1:")) {
            return;
        }
        if (fieldEncryptionService.isConfigured()) {
            incoming.setAppSecret(fieldEncryptionService.encrypt(rawSecret.trim()));
        } else {
            incoming.setAppSecret(rawSecret.trim());
        }
    }

    private Vendor maskVendor(Vendor src) {
        if (src == null) {
            return null;
        }
        Vendor copy = new Vendor();
        copy.setId(src.getId());
        copy.setName(src.getName());
        copy.setPlatform(src.getPlatform());
        copy.setApiUrl(src.getApiUrl());
        copy.setAppKey(src.getAppKey());
        copy.setAppSecret(StringUtils.hasText(src.getAppSecret()) ? MASKED_PLACEHOLDER : "");
        copy.setStatus(src.getStatus());
        copy.setRemark(src.getRemark());
        copy.setTenantId(src.getTenantId());
        copy.setCreateBy(src.getCreateBy());
        copy.setCreateTime(src.getCreateTime());
        copy.setUpdateBy(src.getUpdateBy());
        copy.setUpdateTime(src.getUpdateTime());
        copy.setVersion(src.getVersion());
        return copy;
    }
}
