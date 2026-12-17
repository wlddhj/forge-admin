package com.forge.modules.ai.agent.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.application.ApplicationCatalog.Scope;
import com.forge.modules.ai.dto.agent.ApplicationDtos.Directory;
import com.forge.modules.ai.dto.agent.ApplicationDtos.Entry;
import com.forge.modules.ai.entity.AiApplicationPreference;
import com.forge.modules.ai.mapper.AiApplicationPreferenceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.stream.Collectors;

/** 按账号和操作租户隔离应用偏好。只允许修改当前目录中的标识，不接受客户端提供的排序时间。 */
@Service
@RequiredArgsConstructor
public class ApplicationService {
    private static final int RECENT_LIMIT = 6;
    private final ApplicationCatalog catalog;
    private final AiApplicationPreferenceMapper preferences;

    /** 撤权或下线的应用不出现在任何列表，重新获权后仍保留原来的收藏顺序。 */
    public Directory directory() {
        var scope = catalog.current();
        var keys = scope.entries().stream().map(Entry::key).collect(Collectors.toSet());
        var rows = preferences.selectList(owned(scope)).stream().filter(p -> keys.contains(p.getAppKey())).toList();
        var favorites = rows.stream().filter(p -> p.getFavoriteTime() != null)
                .sorted(Comparator.comparing(AiApplicationPreference::getFavoriteTime)
                        .thenComparing(AiApplicationPreference::getId))
                .map(AiApplicationPreference::getAppKey).toList();
        var recent = rows.stream().filter(p -> p.getVisitTime() != null)
                .sorted(Comparator.comparing(AiApplicationPreference::getVisitTime)
                        .thenComparing(AiApplicationPreference::getId).reversed())
                .limit(RECENT_LIMIT).map(AiApplicationPreference::getAppKey).toList();
        return new Directory(scope.entries(), favorites, recent);
    }

    /** 收藏时间与访问时间独立，取消收藏不删除最近使用。 */
    @Transactional(rollbackFor = Exception.class)
    public void favorite(String key, boolean favorite) {
        save(key, favorite);
    }

    /** 由目标页在成功进入后登记，刷新目录和点击收藏均不得调用。 */
    @Transactional(rollbackFor = Exception.class)
    public void visit(String key) {
        save(key, null);
    }

    private LambdaQueryWrapper<AiApplicationPreference> owned(Scope scope) {
        return new LambdaQueryWrapper<AiApplicationPreference>().eq(AiApplicationPreference::getTenantId, scope.tenant())
                .eq(AiApplicationPreference::getUserId, scope.user());
    }

    /** favorite 为空仅触碰访问时间。首次收藏和首次访问并发时靠唯一键仲裁，冲突方仅更新自己的列。 */
    private void save(String key, Boolean favorite) {
        var scope = catalog.current();
        if (scope.entries().stream().noneMatch(entry -> entry.key().equals(key))) {
            throw new BusinessException(404, "应用不可用，请刷新应用中心");
        }
        var now = LocalDateTime.now();
        if (!Boolean.FALSE.equals(favorite) && !preferences.exists(owned(scope).eq(AiApplicationPreference::getAppKey, key))) {
            var row = new AiApplicationPreference();
            row.setTenantId(scope.tenant());
            row.setUserId(scope.user());
            row.setAppKey(key);
            if (favorite == null) row.setVisitTime(now);
            else row.setFavoriteTime(now);
            try {
                preferences.insert(row);
                return;
            } catch (DuplicateKeyException concurrent) {
                // 唯一键为租户、本人、入口。下方条件更新读取已提交的新行。
            }
        }
        var change = new LambdaUpdateWrapper<AiApplicationPreference>()
                .eq(AiApplicationPreference::getTenantId, scope.tenant())
                .eq(AiApplicationPreference::getUserId, scope.user()).eq(AiApplicationPreference::getAppKey, key);
        if (favorite == null) {
            // 请求乱序完成时不允许较早的访问覆盖较新的时间。
            change.and(w -> w.isNull(AiApplicationPreference::getVisitTime).or().lt(AiApplicationPreference::getVisitTime, now))
                    .set(AiApplicationPreference::getVisitTime, now);
        } else if (favorite) {
            change.isNull(AiApplicationPreference::getFavoriteTime).set(AiApplicationPreference::getFavoriteTime, now);
        } else {
            change.isNotNull(AiApplicationPreference::getFavoriteTime).set(AiApplicationPreference::getFavoriteTime, null);
        }
        // 已经满足目标状态的重复请求按成功处理。
        preferences.update(null, change);
    }
}
