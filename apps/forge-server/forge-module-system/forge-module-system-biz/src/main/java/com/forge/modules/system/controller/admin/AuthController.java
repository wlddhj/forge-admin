package com.forge.modules.system.controller.admin;

import com.forge.framework.web.annotation.RateLimiter;
import com.forge.framework.web.annotation.RepeatSubmit;
import com.forge.framework.security.config.JwtProperties;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.Result;
import com.forge.common.response.ResultCode;
import com.forge.common.utils.IpUtils;
import com.forge.common.utils.UserContext;
import com.forge.modules.system.auth.dto.LoginRequest;
import com.forge.modules.system.auth.dto.LoginResponse;
import com.forge.modules.system.auth.dto.RefreshTokenRequest;
import com.forge.modules.system.auth.dto.UserInfoResponse;
import com.forge.modules.system.auth.dto.FirstLoginChangePasswordRequest;
import com.forge.modules.system.auth.security.JwtTokenProvider;
import com.forge.modules.system.auth.service.CaptchaService;
import com.forge.modules.system.auth.service.LoginAttemptService;
import com.forge.modules.system.auth.service.RefreshTokenService;
import com.forge.modules.system.auth.properties.LoginPolicyProperties;
import com.forge.modules.system.auth.properties.PasswordPolicyProperties;
import com.forge.modules.system.dto.menu.MenuTreeResponse;
import com.forge.modules.system.dto.online.LoginUserSession;
import com.forge.modules.system.entity.SysTenant;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.service.LoginUserSessionService;
import com.forge.modules.system.service.SysLoginLogService;
import com.forge.modules.system.service.SysMenuService;
import com.forge.modules.system.service.SysTenantService;
import com.forge.modules.system.service.SysUserService;
import com.forge.modules.system.service.UserAuthCacheService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 认证控制器
 *
 * @author standadmin
 */
@Slf4j
@Tag(name = "认证管理")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthenticationManager authenticationManager;
    private final JwtTokenProvider jwtTokenProvider;
    private final JwtProperties jwtProperties;
    private final SysUserService sysUserService;
    private final UserAuthCacheService userAuthCacheService;
    private final SysMenuService sysMenuService;
    private final SysLoginLogService sysLoginLogService;
    private final RefreshTokenService refreshTokenService;
    private final LoginUserSessionService loginUserSessionService;
    private final CaptchaService captchaService;
    private final LoginAttemptService loginAttemptService;
    private final LoginPolicyProperties loginPolicyProperties;
    private final PasswordPolicyProperties passwordPolicyProperties;
    private final SysTenantService sysTenantService;
    private final com.forge.framework.tenant.config.TenantProperties tenantProperties;
    private final StringRedisTemplate stringRedisTemplate;

        /**
     * 首次登录强制改密（不走 token 鉴权，使用用户名 + 旧密码鉴权）。
     * 必须放在 tenant ignore-urls 中，否则会被 TenantSecurityWebFilter 拦截。
     */
    @Operation(summary = "首次登录强制改密")
    @PostMapping("/change-password-first-login")
    @RateLimiter(keyType = RateLimiter.KeyType.USERNAME, time = 60, count = 10, message = "改密请求过于频繁，请稍后再试")
    @RepeatSubmit
    public Result<Void> changePasswordFirstLogin(@Valid @RequestBody FirstLoginChangePasswordRequest request) {
        // 解析租户：单租户模式用默认租户；多租户模式从请求体 tenantCode 解析
        Long tenantId;
        if (Boolean.FALSE.equals(tenantProperties.getEnable())) {
            tenantId = 1L;
        } else {
            if (request.getTenantCode() == null || request.getTenantCode().isBlank()) {
                throw new BusinessException(ResultCode.VALIDATE_FAILED, "租户标识不能为空");
            }
            tenantId = sysTenantService.getIdByCode(request.getTenantCode());
            if (tenantId == null) {
                throw new BusinessException(ResultCode.TENANT_NOT_EXISTS);
            }
        }
        sysUserService.firstLoginChangePassword(tenantId, request);
        return Result.success();
    }

    @Operation(summary = "登录")
    @PostMapping("/login")
    @RateLimiter(keyType = RateLimiter.KeyType.USERNAME, time = 60, count = 20, message = "登录请求过于频繁，请稍后再试")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        // 在 try 之前提取客户端信息，确保 catch 中也能访问
        String loginIp = com.forge.common.utils.IpUtils.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");
        String username = request.getUsername();

        // 1. 检查账户锁定状态
        if (loginAttemptService.isLocked(username)) {
            long remainingSeconds = loginAttemptService.getRemainingLockSeconds(username);
            sysLoginLogService.recordLoginLog(username, 0, "账户已锁定，剩余" + remainingSeconds + "秒", loginIp, userAgent);
            return Result.failed("账户已锁定，请" + (remainingSeconds / 60 + 1) + "分钟后重试");
        }

        // 2. 校验验证码
        if (!captchaService.validate(request.getCaptchaId(), request.getCaptchaCode())) {
            sysLoginLogService.recordLoginLog(username, 0, "验证码错误", loginIp, userAgent);
            return Result.failed("验证码错误或已过期");
        }

        // 2.5 解析租户：启用多租户时按 tenantCode 查；关闭时使用默认租户(id=1, code='default')
        Long tenantId;
        SysTenant tenant;
        if (Boolean.FALSE.equals(tenantProperties.getEnable())) {
            // 单租户模式：跳过 tenantCode 校验，使用默认租户
            tenantId = 1L;
            tenant = sysTenantService.getById(tenantId);
            if (tenant == null) {
                // 兜底：若默认租户不存在（迁移未执行），允许继续但 tenant 字段为 null
                log.warn("[登录] 多租户已关闭且默认租户不存在，按无租户上下文处理");
                tenantId = null;
            }
        } else {
            // 多租户模式：tenantCode 必填
            if (request.getTenantCode() == null || request.getTenantCode().isBlank()) {
                sysLoginLogService.recordLoginLog(username, 0, "租户标识未传递", loginIp, userAgent);
                throw new BusinessException(ResultCode.VALIDATE_FAILED, "租户标识不能为空");
            }
            tenantId = sysTenantService.getIdByCode(request.getTenantCode());
            if (tenantId == null) {
                sysLoginLogService.recordLoginLog(username, 0, "租户不存在", loginIp, userAgent);
                throw new BusinessException(ResultCode.TENANT_NOT_EXISTS);
            }
            tenant = sysTenantService.getById(tenantId);
            if (tenant == null) {
                sysLoginLogService.recordLoginLog(username, 0, "租户不存在", loginIp, userAgent);
                throw new BusinessException(ResultCode.TENANT_NOT_EXISTS);
            }
            if (tenant.getStatus() != null && tenant.getStatus() != 1) {
                sysLoginLogService.recordLoginLog(username, 0, "租户已被禁用", loginIp, userAgent);
                throw new BusinessException(ResultCode.TENANT_DISABLED);
            }
            if (tenant.getExpireTime() != null && tenant.getExpireTime().isBefore(java.time.LocalDateTime.now())) {
                sysLoginLogService.recordLoginLog(username, 0, "租户已过期", loginIp, userAgent);
                throw new BusinessException(ResultCode.TENANT_EXPIRED);
            }
        }
        // 单租户模式下 tenantId 可能为 null（默认租户不存在时），不设置 TenantContextHolder
        if (tenantId != null) {
            TenantContextHolder.setTenantId(tenantId);
        }

        try {
            // 认证
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(username, request.getPassword())
            );

            // 获取用户信息（按 tenantId + username 联合过滤）
            SysUser user = sysUserService.getByUsername(tenantId, username);
            if (user == null) {
                loginAttemptService.recordFailure(username);
                return Result.failed("用户不存在");
            }

            // 3. 检查首次登录强制改密
            if (user.getFirstLogin() != null && user.getFirstLogin() == 1) {
                // 返回特殊响应，提示前端跳转改密页
                LoginResponse response = LoginResponse.builder()
                        .needChangePassword(true)
                        .message("首次登录请修改密码")
                        .build();
                return Result.success(response);
            }

            // 生成 tokenId
            String tokenId = java.util.UUID.randomUUID().toString().replace("-", "");

            // 生成 Access Token（使用相同的 tokenId 关联会话，写入 tenantId claim）
            String accessToken = jwtTokenProvider.generateTokenWithId(username, tokenId, tenantId);

            // 生成 Refresh Token
            String refreshToken = refreshTokenService.generateRefreshToken(
                    username, user.getId(), user.getTenantId(),
                    jwtProperties.getRefreshExpiration()
            );

            // 解析客户端信息
            String browser = com.forge.common.utils.IpUtils.getBrowser(userAgent);
            String os = com.forge.common.utils.IpUtils.getOs(userAgent);
            String loginLocation = com.forge.common.utils.IpUtils.getLocationByIp(loginIp);

            // 保存登录会话到 Redis
            long currentTime = System.currentTimeMillis();
            LoginUserSession session = LoginUserSession.builder()
                    .tokenId(tokenId)
                    .userId(user.getId())
                    .username(user.getUsername())
                    .nickname(user.getNickname())
                    .loginIp(loginIp)
                    .loginLocation(loginLocation)
                    .browser(browser)
                    .os(os)
                    .loginTime(currentTime)
                    .lastActiveTime(currentTime)
                    .refreshToken(refreshToken)
                    .build();
            loginUserSessionService.saveSession(session, jwtProperties.getRefreshExpiration());

            // 单点登录 / 并发会话控制
            if (loginPolicyProperties.isSingleSession()) {
                // 单点登录模式：踢掉该用户的其他所有会话
                int kicked = loginUserSessionService.kickOutUserSessions(username, tokenId);
                if (kicked > 0) {
                    log.info("单点登录: 用户 {} 新登录踢出 {} 个旧会话", username, kicked);
                }
            } else {
                // 并发模式：超过 maxConcurrentSessions 时踢出最早的会话
                List<LoginUserSession> userSessions = loginUserSessionService.getSessionsByUsername(username);
                int maxConcurrent = loginPolicyProperties.getMaxConcurrentSessions();
                while (userSessions.size() > maxConcurrent) {
                    // 列表按 loginTime 倒序，最后一个是最早的
                    LoginUserSession oldest = userSessions.remove(userSessions.size() - 1);
                    if (oldest.getTokenId().equals(tokenId)) {
                        continue; // 不踢自己
                    }
                    loginUserSessionService.deleteSession(oldest.getTokenId());
                    log.info("并发会话超限: 用户 {} 踢出最早会话 tokenId={}", username, oldest.getTokenId());
                }
            }

            // 4. 记录登录成功，清除失败计数
            loginAttemptService.recordSuccess(username);

            // 记录登录成功日志
            sysLoginLogService.recordLoginLog(username, 1, "登录成功", loginIp, userAgent);

            // 5. 密码过期检查
            Integer passwordExpireDays = null;
            boolean passwordExpired = false;
            if (user.getPasswordUpdateTime() != null) {
                long elapsedDays = java.time.Duration.between(
                        user.getPasswordUpdateTime(),
                        java.time.LocalDateTime.now()
                ).toDays();
                int expireDays = passwordPolicyProperties.getExpireDays();
                int remaining = (int) (expireDays - elapsedDays);
                if (remaining <= 0) {
                    // 已过期：标记需强制改密
                    passwordExpired = true;
                    user.setFirstLogin(1);
                    sysUserService.updateById(user);
                } else {
                    passwordExpireDays = remaining;
                }
            }

            LoginResponse response = LoginResponse.builder()
                    .accessToken(accessToken)
                    .refreshToken(refreshToken)
                    .tokenType("Bearer")
                    .expiresIn(jwtProperties.getExpiration())
                    .refreshExpiresIn(jwtProperties.getRefreshExpiration())
                    .tenantId(tenantId)
                    .tenantCode(request.getTenantCode())
                    .tenantName(tenant != null ? tenant.getName() : null)
                    .passwordExpireDays(passwordExpireDays)
                    .passwordExpired(passwordExpired)
                    .build();

            // 设置 access_token Cookie（支持 OAuth2 授权码流程的浏览器重定向）
            Cookie tokenCookie = new Cookie("access_token", accessToken);
            tokenCookie.setHttpOnly(true);
            tokenCookie.setPath("/");
            tokenCookie.setMaxAge(jwtProperties.getExpiration().intValue());
            httpResponse.addCookie(tokenCookie);

            return Result.success(response);
        } catch (BadCredentialsException e) {
            // 5. 记录登录失败，增加失败计数
            loginAttemptService.recordFailure(username);
            // 记录登录失败日志
            sysLoginLogService.recordLoginLog(username, 0, "用户名或密码错误", loginIp, userAgent);
            // 返回业务错误（HTTP 200 + code 5102），避免前端误判为 token 过期触发刷新流程
            return Result.failed(5102, "用户名或密码错误");
        } catch (Exception e) {
            // 记录登录失败日志
            sysLoginLogService.recordLoginLog(username, 0, "登录失败：" + e.getMessage(), loginIp, userAgent);
            return Result.failed("登录失败：" + e.getMessage());
        }
    }

    @Operation(summary = "获取验证码")
    @GetMapping("/captcha")
    public Result<com.forge.modules.system.auth.dto.CaptchaResponse> getCaptcha() {
        return Result.success(captchaService.generate());
    }

    /**
     * 返回当前用户及数据库中最新的权限。请求仍使用旧权限时，失效该用户的认证缓存供下次请求重载。
     */
    @Operation(summary = "获取当前用户信息")
    @GetMapping("/userinfo")
    public Result<UserInfoResponse> getUserInfo() {
        String username = UserContext.getCurrentUsername();
        if (username == null) {
            return Result.failed("未登录");
        }

        return inLoginTenant(() -> currentUserInfo(username));
    }

    /** 身份、角色绑定与套餐按账号归属租户查询，查询菜单时同样适用。 */
    private Result<UserInfoResponse> currentUserInfo(String username) {
        Long userTenantId = TenantContextHolder.getRequiredTenantId();
        SysUser user = sysUserService.getByUsername(userTenantId, username);
        if (user == null || !Objects.equals(user.getId(), UserContext.getCurrentUserId())
                || !Integer.valueOf(1).equals(user.getStatus())) {
            userAuthCacheService.evictUser(userTenantId, username);
            return Result.failed("账号不可用，请重新登录");
        }
        List<String> roles = sysUserService.getUserRoleCodes(user.getId());
        List<String> permissions = sysUserService.getUserPermissionCodes(user);

        // SQL 调整可能只改变管理身份而保持权限码不变。按账号归属租户失效，不用平台切换后的租户。
        var current = UserContext.get();
        var cachedRoles = current.getRoles() == null ? Set.<String>of() : current.getRoles().stream()
                .map(UserContext.DataScopeRoleInfo::getRoleCode).collect(Collectors.toSet());
        Authentication authentication = SecurityHelper.getAuthentication();
        if (authentication != null && (!Objects.equals(current.getAccountType(), user.getAccountType())
                || !cachedRoles.equals(Set.copyOf(roles))
                || !Set.copyOf(permissions).equals(authentication.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority).collect(Collectors.toSet())))) {
            userAuthCacheService.evictUser(userTenantId, username);
            userAuthCacheService.evictUserMenu(user.getId());
        }

        // 密码过期检查
        Integer passwordExpireDays = null;
        boolean passwordExpired = false;
        if (user.getPasswordUpdateTime() != null) {
            long elapsedDays = java.time.Duration.between(
                    user.getPasswordUpdateTime(),
                    java.time.LocalDateTime.now()
            ).toDays();
            int expireDays = passwordPolicyProperties.getExpireDays();
            int remaining = (int) (expireDays - elapsedDays);
            if (remaining <= 0) {
                passwordExpired = true;
            } else {
                passwordExpireDays = remaining;
            }
        }

        UserInfoResponse response = UserInfoResponse.builder()
                .userId(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .avatar(user.getAvatar())
                .deptId(user.getDeptId())
                .roles(roles)
                .permissions(permissions)
                .passwordExpireDays(passwordExpireDays)
                .passwordExpired(passwordExpired)
                .tenantId(user.getTenantId())
                .accountType(user.getAccountType())
                .build();

        return Result.success(response);
    }

    /** 平台切换业务租户后，仍从账号所属租户加载角色菜单，避免清缓存后菜单消失。 */
    @Operation(summary = "获取当前用户菜单")
    @GetMapping("/menus")
    public Result<List<MenuTreeResponse>> getUserMenus() {
        Long userId = UserContext.getCurrentUserId();
        if (userId == null) {
            return Result.failed("未登录");
        }
        return inLoginTenant(() -> Result.success(sysMenuService.getUserMenuTree(userId)));
    }

    /** 登录态查询不关闭租户插件。结束后还原业务租户和忽略开关，包括异常分支。 */
    private <T> T inLoginTenant(Supplier<T> query) {
        Long tenantId = UserContext.get().getTenantId();
        if (tenantId == null || tenantId <= 0) {
            if (!Boolean.FALSE.equals(tenantProperties.getEnable())) throw new BusinessException(ResultCode.FORBIDDEN);
            tenantId = 1L;
        }
        Long previous = TenantContextHolder.getTenantId();
        boolean ignored = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setTenantId(tenantId);
            TenantContextHolder.setIgnore(false);
            return query.get();
        } finally {
            TenantContextHolder.setTenantId(previous);
            TenantContextHolder.setIgnore(ignored);
        }
    }

    @Operation(summary = "退出登录")
    @PostMapping("/logout")
    public Result<Void> logout(HttpServletRequest request, HttpServletResponse httpResponse) {
        // 从 Authorization header 获取 Access Token
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String accessToken = authHeader.substring(7);
            try {
                // 从 Token 中获取 tokenId 并删除会话
                String tokenId = jwtTokenProvider.getTokenId(accessToken);
                if (tokenId != null) {
                    loginUserSessionService.deleteSession(tokenId);
                    log.info("用户退出登录，删除会话: tokenId={}", tokenId);
                }
            } catch (Exception e) {
                log.warn("退出登录时解析 Token 失败: {}", e.getMessage());
            }
        }

        // 删除 Refresh Token
        String refreshToken = request.getHeader("X-Refresh-Token");
        if (refreshToken != null) {
            refreshTokenService.deleteRefreshToken(refreshToken);
        }

        // 清除用户上下文
        UserContext.clear();
        TenantContextHolder.clear();

        // 清除 access_token Cookie
        Cookie tokenCookie = new Cookie("access_token", null);
        tokenCookie.setHttpOnly(true);
        tokenCookie.setPath("/");
        tokenCookie.setMaxAge(0);
        httpResponse.addCookie(tokenCookie);

        return Result.success();
    }

    @Operation(summary = "心跳接口")
    @PostMapping("/heartbeat")
    public Result<Void> heartbeat(HttpServletRequest request) {
        // 从 Authorization header 获取 Access Token
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String accessToken = authHeader.substring(7);
            try {
                String tokenId = jwtTokenProvider.getTokenId(accessToken);
                if (tokenId != null) {
                    loginUserSessionService.updateLastActiveTime(tokenId);
                }
            } catch (Exception e) {
                log.warn("心跳更新失败: {}", e.getMessage());
            }
        }
        return Result.success();
    }

    @Operation(summary = "刷新 Token")
    @PostMapping("/refresh")
    public Result<LoginResponse> refreshToken(@Valid @RequestBody RefreshTokenRequest request,
                                               HttpServletRequest httpRequest) {
        String refreshToken = request.getRefreshToken();

        RefreshTokenService.RefreshIdentity identity = refreshTokenService.verify(refreshToken);
        if (identity == null) {
            checkRefreshFailureLimit(httpRequest);
            return Result.failed("刷新令牌无效或已过期");
        }

        Long tenantId = identity.tenantId();
        if (Boolean.TRUE.equals(tenantProperties.getEnable())) {
            SysTenant tenant = sysTenantService.getById(tenantId);
            if (tenant == null || !Integer.valueOf(1).equals(tenant.getStatus())
                    || (tenant.getExpireTime() != null && tenant.getExpireTime().isBefore(java.time.LocalDateTime.now()))) {
                return Result.failed("租户不可用");
            }
        }

        SysUser user;
        Long previousTenant = TenantContextHolder.getTenantId();
        boolean previousIgnore = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setTenantId(tenantId);
            TenantContextHolder.setIgnore(false);
            user = sysUserService.getByUsername(tenantId, identity.username());
        } finally {
            TenantContextHolder.setTenantId(previousTenant);
            TenantContextHolder.setIgnore(previousIgnore);
        }
        if (user == null || !Objects.equals(user.getId(), identity.userId())
                || !Integer.valueOf(1).equals(user.getStatus())
                || Integer.valueOf(1).equals(user.getFirstLogin())) {
            return Result.failed("用户不可用，请重新登录");
        }

        String tokenId = java.util.UUID.randomUUID().toString().replace("-", "");
        String newAccessToken = jwtTokenProvider.generateTokenWithId(user.getUsername(), tokenId, tenantId);
        String loginIp = IpUtils.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");
        long currentTime = System.currentTimeMillis();
        LoginUserSession session = LoginUserSession.builder()
                .tokenId(tokenId)
                .userId(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .loginIp(loginIp)
                .loginLocation(IpUtils.getLocationByIp(loginIp))
                .browser(IpUtils.getBrowser(userAgent))
                .os(IpUtils.getOs(userAgent))
                .loginTime(currentTime)
                .lastActiveTime(currentTime)
                .build();

        String newRefreshToken = refreshTokenService.generateRefreshToken(
                user.getUsername(), user.getId(), tenantId, jwtProperties.getRefreshExpiration());
        session.setRefreshToken(newRefreshToken);
        boolean consumed = false;
        try {
            loginUserSessionService.saveSession(session, jwtProperties.getRefreshExpiration());
            consumed = refreshTokenService.consume(refreshToken, identity);
            if (!consumed) {
                return Result.failed("刷新令牌无效或已过期");
            }
        } finally {
            if (!consumed) {
                refreshTokenService.deleteRefreshToken(newRefreshToken);
                loginUserSessionService.deleteSession(tokenId);
            }
        }

        LoginResponse response = LoginResponse.builder()
                .accessToken(newAccessToken)
                .refreshToken(newRefreshToken)
                .tokenType("Bearer")
                .expiresIn(jwtProperties.getExpiration())
                .refreshExpiresIn(jwtProperties.getRefreshExpiration())
                .tenantId(tenantId)
                .build();

        return Result.success(response);
    }

    /**
     * 无效刷新令牌的 IP 计数限流：60 秒内超过 10 次失败视为枚举攻击，临时封禁。
     * 替代原先对全部刷新请求按 IP 限流 30 次/分钟的做法——同出口 IP 的正常用户
     * 会在 Token 到期集中刷新时被误伤（"Token刷新请求过于频繁"即来源于此）。
     */
    private void checkRefreshFailureLimit(HttpServletRequest httpRequest) {
        String ip = com.forge.common.utils.IpUtils.getClientIp(httpRequest);
        String key = "auth:refresh:fail:" + ip;
        Long count = stringRedisTemplate.opsForValue().increment(key);
        if (count != null && count == 1) {
            stringRedisTemplate.expire(key, java.time.Duration.ofSeconds(60));
        }
        if (count != null && count > 10) {
            log.warn("刷新令牌校验失败次数过多: ip={}, count={}", ip, count);
            throw new com.forge.common.exception.BusinessException(429, "刷新失败次数过多，请稍后再试");
        }
    }
}
