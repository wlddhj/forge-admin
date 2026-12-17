package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 本人在当前租户的应用入口偏好。只存标识和时间，不保存应用文案、对话或业务内容。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_application_preference")
public class AiApplicationPreference extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 登录用户编号，平台管理员也只读写本人记录。 */
    private Long userId;
    /** 入口类型和稳定编号或代码，不能作为 URL 使用。 */
    private String appKey;
    /** 为空表示未收藏。重复收藏保留原排序。 */
    private LocalDateTime favoriteTime;
    /** 为空表示尚未成功进入该应用。 */
    private LocalDateTime visitTime;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
