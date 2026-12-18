package com.forge.modules.ai.mapper;

import com.forge.modules.ai.dto.agent.AssistantDtos.Method;
import com.forge.modules.ai.dto.agent.AssistantDtos.Selection;
import com.forge.modules.ai.dto.agent.AssistantDtos.Setting;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 个人设置与方法引用均显式绑定当前租户和本人。回复主键和运行主键绝不混查。 */
@Mapper
public interface AiAssistantMapper {
    /** 未设置时返回空。 */
    Setting setting(@Param("tenant") long tenant, @Param("user") long user);

    /** 首次写入本人默认目标或执行重置。重置使旧方法选择失效，唯一键冲突返回 0。 */
    int insertSetting(@Param("tenant") long tenant, @Param("user") long user, @Param("key") String key,
                      @Param("reset") boolean reset);

    /** 按已读版本更新本人设置，仅重置时递增方法版本。未匹配有效记录时返回 0。 */
    int updateSetting(@Param("tenant") long tenant, @Param("user") long user, @Param("key") String key,
                      @Param("revision") int revision, @Param("reset") boolean reset);

    /** 仅允许本人查询仍存在的交互运行或普通会话回复。 */
    boolean ownsTurn(@Param("tenant") long tenant, @Param("user") long user,
                     @Param("run") Long run, @Param("reply") Long reply);

    /** 注册时同时核对当前方法归属、删除状态和重置版本。返回零表示本次选择已失效。 */
    int attach(@Param("tenant") long tenant, @Param("user") long user,
               @Param("run") Long run, @Param("reply") Long reply, @Param("choice") Selection choice);

    /** 每次请求前重新读取本轮有效的个人方法，删除或重置后返回空。 */
    Method selected(@Param("tenant") long tenant, @Param("user") long user,
                    @Param("run") Long run, @Param("reply") Long reply);

    /** 从短期历史中排除曾使用个人方法的回答，包括方法已经被删除的情况。 */
    List<Long> referenced(@Param("tenant") long tenant, @Param("ids") List<Long> ids, @Param("agent") boolean agent);
}
