package com.forge.modules.system.auth.service;

import com.forge.modules.system.auth.dto.CorpBindingRequest;
import com.forge.modules.system.auth.dto.CorpBindingResponse;
import com.forge.modules.system.auth.dto.LoginResponse;
import com.forge.modules.system.auth.dto.SocialUserResponse;

import java.util.List;

/**
 * 社交登录服务接口
 */
public interface SocialAuthService {

    /**
     * 生成第三方授权URL
     *
     * @param source 平台标识（wechat/dingtalk）
     * @return 授权URL
     */
    String getAuthorizeUrl(String source);

    /**
     * 处理OAuth2回调
     *
     * @param source 平台标识
     * @param code   授权码
     * @param state  状态参数
     * @param httpRequest HTTP请求
     * @return 登录响应（已绑定时），null 表示未绑定（需要先绑定账号）
     */
    LoginResponse handleCallback(String source, String code, String state, jakarta.servlet.http.HttpServletRequest httpRequest);

    /**
     * 获取未绑定社交用户的临时token（回调时使用）
     *
     * @param source 平台标识
     * @param code   授权码
     * @param state  状态参数
     * @return 临时token
     */
    String getUnboundTempToken(String source, String code, String state);

    /**
     * 绑定社交账号到当前登录用户
     *
     * @param userId    系统用户ID
     * @param tempToken 临时token
     */
    void bindSocialAccount(Long userId, String tempToken);

    /**
     * 解绑社交账号
     *
     * @param userId 系统用户ID
     * @param source 平台标识
     */
    void unbindSocialAccount(Long userId, String source);

    /**
     * 获取用户已绑定的社交账号列表
     *
     * @param userId 系统用户ID
     * @return 绑定列表
     */
    List<SocialUserResponse> listBindings(Long userId);

    /**
     * 查询当前可管理用户的企业 IM userid 绑定（企业微信/钉钉）
     *
     * @param userId 系统用户ID
     * @return 绑定视图（未绑定字段为 null）
     */
    CorpBindingResponse getCorpBinding(Long userId);

    /**
     * 校验可管理范围后全量保存企业 IM userid 绑定。非空时新增或更新，空值则解绑。
     *
     * @param userId  系统用户ID
     * @param request weworkUserid / dingtalkUserid
     */
    void saveCorpBinding(Long userId, CorpBindingRequest request);
}
