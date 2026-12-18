package com.forge.modules.ai.mapper;

import com.forge.modules.ai.dto.agent.McpDtos.Call;
import com.forge.modules.ai.dto.agent.McpDtos.Setting;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** MCP 租户登记、跨节点限流及调用审计。所有读写都显式指定操作租户。 */
@Mapper
public interface AiMcpMapper {
    /** 读取登记和版本，未登记时为空。 */
    Setting setting(@Param("tenant") long tenant);

    /** 租户唯一键仲裁首次保存。 */
    int insertSetting(@Param("tenant") long tenant, @Param("user") long user, @Param("code") String code,
                      @Param("hash") String hash);

    /** 按版本更换或停用接入，不重置限流窗口。 */
    int updateSetting(@Param("tenant") long tenant, @Param("user") long user, @Param("code") String code,
                      @Param("hash") String hash, @Param("revision") int revision);

    /** 租户所有真实请求共享预算，回执另传启用版本，测试与汇总传空。 */
    int acquire(@Param("tenant") long tenant, @Param("revision") Integer revision, @Param("quota") int quota);

    /** 外部通信前先登记调用。动态调用只记已授权的远端工具名，审计不可用时禁止出站。 */
    int beginCall(@Param("tenant") long tenant, @Param("user") long user, @Param("key") String key,
                  @Param("tool") String tool, @Param("code") String code, @Param("remoteTool") String remoteTool);

    /** 仅完成本租户尚未结束的这一次调用，超时详情只写本地生成的阶段和时限。 */
    int finishCall(@Param("tenant") long tenant, @Param("key") String key, @Param("result") String result,
                   @Param("elapsed") int elapsed, @Param("timeoutDetail") String timeoutDetail);

    /** 按提交次序查看最近二十次查询。 */
    List<Call> recent(@Param("tenant") long tenant);
}
