package com.forge.modules.ai.mapper;

import com.forge.modules.ai.entity.AiBotExecution;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Save;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Stored;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Usage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.util.List;

/** 只管理本租户的 BOT 身份，使用 MCP 审计作为日额度流水，不依赖单节点缓存。 */
@Mapper
public interface AiBotIdentityMapper {
    /** 当前租户下的身份总数。 */
    long count(@Param("tenant") long tenant);

    /** 稳定按新建顺序分页，不返回创建人或凭据。 */
    List<Stored> list(@Param("tenant") long tenant, @Param("offset") long offset, @Param("size") int size);

    /** 按需锁定身份。非锁定复核必须获取最新版本，不能复用一级缓存。 */
    Stored find(@Param("tenant") long tenant, @Param("id") long id, @Param("lock") boolean lock);

    /** 新建非登录身份，不写系统用户、角色或个人授权。 */
    int create(@Param("tenant") long tenant, @Param("user") long user, @Param("input") Save input,
               @Param("bindings") String bindings);

    /** 同步更换日限额与授权集合，按版本控制写入，已用次数不会被重置。 */
    int edit(@Param("tenant") long tenant, @Param("user") long user, @Param("id") long id,
             @Param("input") Save input, @Param("bindings") String bindings);

    /** 停用时递增版本，使在途请求和旧确认失效。 */
    int disable(@Param("tenant") long tenant, @Param("user") long user, @Param("id") long id,
                @Param("revision") int revision);

    /** 按上海日期批量统计非空身份集合，列表和准入共用相同口径。 */
    List<Usage> usage(@Param("tenant") long tenant, @Param("ids") List<Long> ids, @Param("day") LocalDate day);

    /** 仅在准入事务内锁定仍可采样的巡检。返回库内截止时刻，供等待身份锁结束后再次判断是否超时。 */
    LocalDateTime lockAttempt(@Param("tenant") long tenant, @Param("row") AiBotExecution row);

    /** 先写 PENDING 审计占用一次额度，系统身份为 0，发起管理员只记录到创建人。人工验证的 execution 为空。 */
    int begin(@Param("tenant") long tenant, @Param("actor") long actor, @Param("identity") Stored identity,
              @Param("day") LocalDate day, @Param("key") String key, @Param("service") String service,
              @Param("tool") String tool, @Param("execution") Long execution);
}
