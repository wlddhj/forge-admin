package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.ai.dto.agent.MemoryDtos.Activity;
import com.forge.modules.ai.dto.agent.MemoryDtos.ChatTurn;
import com.forge.modules.ai.dto.agent.MemoryDtos.Setting;
import com.forge.modules.ai.entity.AiMemory;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 长期记忆、个人开关及不含原文的采纳记录。所有外键查询仍显式限定租户。 */
@Mapper
public interface AiMemoryMapper extends BaseMapper<AiMemory> {
    /** 沿回复的父消息定位当前租户、本人的已完成问答，缺失或不匹配时返回空。 */
    ChatTurn ownedChatTurn(@Param("tenant") long tenant, @Param("user") long user, @Param("reply") long reply);

    /** 读取本人设置，未选择过返回空。 */
    Setting setting(@Param("tenant") long tenant, @Param("user") long user);

    /** 首次设置本人召回开关，版本从 1 开始。唯一键冲突返回 0，保留已有选择。 */
    int insertSetting(@Param("tenant") long tenant, @Param("user") long user, @Param("enabled") boolean enabled);

    /** 按本人已读版本更新召回开关，版本不匹配或记录已删除时返回 0。 */
    int updateSetting(@Param("tenant") long tenant, @Param("user") long user,
                      @Param("enabled") boolean enabled, @Param("revision") int revision);

    /** 删除时同时擦除正文、关键词和来源，保留事件定位和版本。 */
    int erase(@Param("row") AiMemory row);

    /** 保存同一事务内的采纳或召回坐标，不接收客户端提供的事件。 */
    int logAction(@Param("tenant") long tenant, @Param("user") long user, @Param("action") String action,
                  @Param("row") AiMemory row, @Param("setting") Integer setting,
                  @Param("run") Long run, @Param("reply") Long reply);

    /** 租户发布者也只能查本人确认与使用记录。 */
    Page<Activity> history(Page<Activity> page, @Param("tenant") long tenant, @Param("user") long user);

    /** 只读两个独立范围最近命中的有效条目。关键词按字面匹配，输入不作为 SQL 表达式。 */
    List<AiMemory> matches(@Param("tenant") long tenant, @Param("user") long user,
                           @Param("scope") String scope, @Param("question") String question);

    /** 重读首次已选版本，退出、纠错、删除或过期后立即移除。 */
    List<AiMemory> selected(@Param("tenant") long tenant, @Param("user") long user,
                            @Param("run") Long run, @Param("reply") Long reply);

    /** 过滤使用过记忆的上轮回答，包括撤销和过期前的版本。调用方必须传入非空的有权可见记录编号。 */
    List<Long> recalled(@Param("tenant") long tenant, @Param("ids") List<Long> ids,
                        @Param("agent") boolean agent);
}
