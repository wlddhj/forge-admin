package com.forge.modules.screen.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.aop.TenantIgnore;
import com.forge.modules.system.api.tenant.TenantApi;
import com.forge.modules.screen.dto.ScreenRuntimeResponse;
import com.forge.modules.screen.dto.ScreenCopyRequest;
import com.forge.modules.screen.dto.ScreenPageRequest;
import com.forge.modules.screen.dto.ScreenRequest;
import com.forge.modules.screen.dto.ScreenResponse;
import com.forge.modules.screen.entity.SysScreen;
import com.forge.modules.screen.enums.ScreenStatus;
import com.forge.modules.screen.mapper.SysScreenMapper;
import com.forge.modules.screen.service.ScreenAccessService;
import com.forge.modules.screen.service.SysScreenService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 大屏管理服务实现
 *
 * @author standadmin
 */
@Service
@RequiredArgsConstructor
public class SysScreenServiceImpl implements SysScreenService {

    private final SysScreenMapper mapper;
    private final ScreenAccessService accessService;
    private final TenantApi tenants;

    @Override
    public Page<ScreenResponse> page(ScreenPageRequest request) {
        Page<SysScreen> p = new Page<>(request.getPageNum(), request.getPageSize());
        LambdaQueryWrapper<SysScreen> qw = new LambdaQueryWrapper<>();
        if (request.getName() != null && !request.getName().isBlank()) {
            qw.like(SysScreen::getName, request.getName());
        }
        if (request.getStatus() != null) {
            qw.eq(SysScreen::getStatus, request.getStatus());
        }
        qw.orderByDesc(SysScreen::getUpdateTime);

        Page<SysScreen> result = mapper.selectPage(p, qw);
        Page<ScreenResponse> out = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
        List<ScreenResponse> records = result.getRecords().stream().map(this::toResponse).toList();
        out.setRecords(records);
        return out;
    }

    @Override
    public ScreenResponse getById(Long id) {
        SysScreen entity = mapper.selectById(id);
        if (entity == null) {
            throw new BusinessException("大屏不存在");
        }
        return toResponse(entity);
    }

    @Override
    public ScreenRuntimeResponse getByCode(String code) {
        SysScreen entity = mapper.selectOne(new LambdaQueryWrapper<SysScreen>().eq(SysScreen::getCode, code));
        if (entity == null || !Integer.valueOf(ScreenStatus.PUBLISHED.getCode()).equals(entity.getStatus())) {
            throw new BusinessException(404, "大屏不存在或未发布");
        }
        if (!Integer.valueOf(1).equals(entity.getIsPublic())) {
            UserContext user = UserContext.get();
            if (user == null) {
                throw new BusinessException(403, "大屏未公开，请登录后访问");
            }
            if (Integer.valueOf(1).equals(entity.getAccessType())) {
                List<Long> allowed = accessService.listRoleIdsByScreenId(entity.getId());
                if (user.getRoles() == null || user.getRoles().stream()
                        .noneMatch(role -> allowed.contains(role.getRoleId()))) {
                    throw new BusinessException(403, "您没有访问该大屏的权限");
                }
            }
        }
        return toRuntimeResponse(entity);
    }

    @Override
    @TenantIgnore
    public ScreenRuntimeResponse getPublicByCode(Long tenantId, String code) {
        tenants.validTenant(tenantId);
        SysScreen entity = mapper.selectOne(new LambdaQueryWrapper<SysScreen>()
                .eq(SysScreen::getTenantId, tenantId)
                .eq(SysScreen::getCode, code)
                .eq(SysScreen::getStatus, ScreenStatus.PUBLISHED.getCode())
                .eq(SysScreen::getIsPublic, 1));
        if (entity == null) {
            throw new BusinessException(404, "公开大屏不存在");
        }
        return toRuntimeResponse(entity);
    }

    private ScreenRuntimeResponse toRuntimeResponse(SysScreen entity) {
        return new ScreenRuntimeResponse(entity.getCode(), entity.getName(), entity.getConfig(), entity.getTheme());
    }

    @Override
    @Transactional
    public Long create(ScreenRequest request) {
        SysScreen entity = new SysScreen();
        BeanUtils.copyProperties(request, entity, "config");
        entity.setConfigDraft(request.getConfig());
        entity.setStatus(ScreenStatus.DRAFT.getCode());
        entity.setVersion(1);
        entity.setTheme(request.getTheme() != null ? request.getTheme() : "dark-tech");
        if (entity.getIsPublic() == null) entity.setIsPublic(0);
        if (entity.getAccessType() == null) entity.setAccessType(0);
        mapper.insert(entity);
        if (entity.getAccessType() == 1 && request.getRoleIds() != null) {
            accessService.setScreenRoles(entity.getId(), request.getRoleIds());
        }
        return entity.getId();
    }

    @Override
    @Transactional
    public void update(ScreenRequest request) {
        if (request.getId() == null) {
            throw new BusinessException("ID 不能为空");
        }
        SysScreen current = mapper.selectById(request.getId());
        if (current == null) {
            throw new BusinessException(404, "大屏不存在");
        }
        SysScreen patch = new SysScreen();
        BeanUtils.copyProperties(request, patch, "config");
        patch.setConfigDraft(request.getConfig());
        patch.setVersion(current.getVersion());
        if (mapper.updateById(patch) == 0) {
            throw new BusinessException(409, "大屏已被更新，请刷新后重试");
        }

        Integer accessType = request.getAccessType() != null ? request.getAccessType() : current.getAccessType();
        if (request.getAccessType() != null && !Integer.valueOf(1).equals(accessType)) {
            accessService.setScreenRoles(patch.getId(), List.of());
        } else if (Integer.valueOf(1).equals(accessType) && request.getRoleIds() != null) {
            accessService.setScreenRoles(patch.getId(), request.getRoleIds());
        }
    }

    @Override
    @Transactional
    public void delete(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return;
        for (Long id : ids) {
            accessService.setScreenRoles(id, List.of());
        }
        mapper.deleteBatchIds(ids);
    }

    @Override
    @Transactional
    public void publish(String code) {
        SysScreen entity = mapper.selectOne(
            new LambdaQueryWrapper<SysScreen>().eq(SysScreen::getCode, code));
        if (entity == null) {
            throw new BusinessException("大屏不存在: " + code);
        }
        if (entity.getConfigDraft() == null || entity.getConfigDraft().isBlank()) {
            throw new BusinessException(400, "请先保存大屏草稿");
        }
        SysScreen patch = new SysScreen();
        patch.setId(entity.getId());
        patch.setVersion(entity.getVersion());
        patch.setConfig(entity.getConfigDraft());
        patch.setStatus(ScreenStatus.PUBLISHED.getCode());
        if (mapper.updateById(patch) == 0) {
            throw new BusinessException(409, "草稿已被更新，请刷新后重新发布");
        }
    }

    @Override
    @Transactional
    public Long copy(String sourceCode, ScreenCopyRequest request) {
        SysScreen src = mapper.selectOne(
            new LambdaQueryWrapper<SysScreen>().eq(SysScreen::getCode, sourceCode));
        if (src == null) {
            throw new BusinessException("源大屏不存在: " + sourceCode);
        }
        SysScreen dst = new SysScreen();
        dst.setCode(request.getNewCode());
        dst.setName(request.getNewName());
        dst.setConfig(src.getConfig());
        dst.setConfigDraft(src.getConfigDraft());
        dst.setTheme(src.getTheme());
        dst.setStatus(ScreenStatus.DRAFT.getCode());
        dst.setVersion(1);
        dst.setIsPublic(src.getIsPublic());
        dst.setAccessType(src.getAccessType());
        mapper.insert(dst);
        // 复制大屏的同时复制角色授权
        if (src.getAccessType() != null && src.getAccessType() == 1) {
            List<Long> srcRoles = accessService.listRoleIdsByScreenId(src.getId());
            accessService.setScreenRoles(dst.getId(), new ArrayList<>(srcRoles));
        }
        return dst.getId();
    }

    private ScreenResponse toResponse(SysScreen entity) {
        ScreenResponse resp = new ScreenResponse();
        BeanUtils.copyProperties(entity, resp);
        if (entity.getAccessType() != null && entity.getAccessType() == 1) {
            resp.setRoleIds(accessService.listRoleIdsByScreenId(entity.getId()));
        } else {
            resp.setRoleIds(new ArrayList<>());
        }
        return resp;
    }
}
