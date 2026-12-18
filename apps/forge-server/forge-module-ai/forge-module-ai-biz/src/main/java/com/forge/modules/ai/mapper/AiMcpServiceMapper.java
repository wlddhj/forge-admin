package com.forge.modules.ai.mapper;

import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Row;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 租户在线服务登记。目录查询与密文读取分开，写入必须限定活动行及其版本。 */
@Mapper
public interface AiMcpServiceMapper {
    /** 列出本租户登记，不读取密文。 */
    List<Row> list(@Param("tenant") long tenant);

    /** 选用为回执服务时锁定登记，与编辑、删除及撤权互斥。 */
    Row lock(@Param("tenant") long tenant, @Param("code") String code);

    /** 仅在当前租户按主键取活动服务。 */
    Row find(@Param("tenant") long tenant, @Param("id") long id);

    /** 查询同租户的唯一服务编码，返回后调用方再按区分大小写规则确认。 */
    Row byCode(@Param("tenant") long tenant, @Param("code") String code);

    /** 只为指定服务版本加载密文，禁止列表批量解密。 */
    String credential(@Param("tenant") long tenant, @Param("row") Row row);

    /** 写入初始关闭且未测试的在线服务，重名由数据库仲裁。 */
    int create(@Param("tenant") long tenant, @Param("user") long user, @Param("row") Row row,
               @Param("cipher") String cipher);

    /** 按租户、服务和版本单独调整时限，保留凭据、发现结果和授权。 */
    int updateTimeout(@Param("tenant") long tenant, @Param("user") long user, @Param("row") Row row,
                      @Param("timeoutSeconds") Integer timeoutSeconds);

    /** 修改服务后废弃测试结果与授权，凭据始终重新绑定。 */
    int edit(@Param("tenant") long tenant, @Param("user") long user, @Param("row") Row row,
             @Param("cipher") String cipher);

    /** 按服务版本原子更新工具、授权、公开仓库编号及核验方式，撤销时一并清空。 */
    int tools(@Param("tenant") long tenant, @Param("user") long user, @Param("row") Row row,
              @Param("catalog") String catalog, @Param("grants") String grants, @Param("tested") boolean tested,
              @Param("publicRepositoryId") Long publicRepositoryId,
              @Param("authenticatedVerification") boolean authenticatedVerification);

    /** 逻辑删除时一并销毁令牌和工具快照。 */
    int remove(@Param("tenant") long tenant, @Param("user") long user, @Param("row") Row row);

    /** 首次管理在线服务时准备租户限流窗口，不启用回执。 */
    int ensureSetting(@Param("tenant") long tenant, @Param("user") long user);

    /** 按原始绑定指纹解除回执，避免移除同编码的预置服务。 */
    int unbind(@Param("tenant") long tenant, @Param("user") long user, @Param("code") String code,
               @Param("hash") String hash);
}
