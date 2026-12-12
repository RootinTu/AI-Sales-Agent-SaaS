package com.yourcompany.salesagent.shared.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import com.yourcompany.salesagent.auth.security.AuthPrincipal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 公网入口防爆破与高频 AI 接口限流过滤器：
 * <ul>
 *   <li>登录 / 刷新 Token：按客户端 IP 限流防撞库</li>
 *   <li>Telegram / 飞书公网 Webhook：按 IP 限制洪峰</li>
 *   <li>套餐激活码兑换：按用户严格限流防暴力猜码</li>
 *   <li>AI 对话 / 起草 / 分析 / 知识库问答：按用户限流防止滥用刷光模型额度</li>
 * </ul>
 */
@Component
public class ApiRateLimitFilter extends OncePerRequestFilter {

	private static final long WINDOW_SECONDS = 60L;

	private final InMemoryRateLimiter rateLimiter;
	private final RateLimitProperties properties;

	public ApiRateLimitFilter(InMemoryRateLimiter rateLimiter, RateLimitProperties properties) {
		this.rateLimiter = rateLimiter;
		this.properties = properties;
	}

	@Override
	protected void doFilterInternal(
			HttpServletRequest request,
			HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {
		if (!properties.isEnabled() || !"POST".equalsIgnoreCase(request.getMethod())) {
			filterChain.doFilter(request, response);
			return;
		}
		var path = request.getRequestURI();
		var rule = matchRule(path);
		if (rule == null) {
			filterChain.doFilter(request, response);
			return;
		}

		var subject = rule.byAuthenticatedUser ? resolveUserOrIp(request) : resolveClientIp(request);
		var decision = rateLimiter.tryConsume(rule.bucketPrefix + ":" + subject, rule.maxPerMinute, WINDOW_SECONDS);
		if (!decision.allowed()) {
			response.setStatus(429);
			response.setCharacterEncoding(StandardCharsets.UTF_8.name());
			response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
			response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
			response.setHeader("X-RateLimit-Remaining", "0");
			response.getWriter().write(
					"{\"title\":\"Too Many Requests\",\"status\":429,\"detail\":\""
							+ rule.rejectMessage
							+ "（请 " + decision.retryAfterSeconds() + " 秒后重试）\"}");
			return;
		}
		response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining()));
		filterChain.doFilter(request, response);
	}

	private Rule matchRule(String path) {
		if (!StringUtils.hasText(path)) {
			return null;
		}
		if ("/api/public/auth/login".equals(path)) {
			return new Rule("login", properties.getLoginPerMinute(), false, "登录尝试过于频繁");
		}
		if ("/api/public/auth/refresh".equals(path)) {
			return new Rule("refresh", properties.getRefreshPerMinute(), false, "令牌刷新过于频繁");
		}
		if (path.startsWith("/api/public/telegram/webhook/") || path.startsWith("/api/public/feishu/webhook/")) {
			return new Rule("webhook", properties.getWebhookPerMinute(), false, "回调请求频率过高");
		}
		if ("/api/v1/admin/team/redeem-license".equals(path)) {
			return new Rule("redeem", properties.getRedeemPerMinute(), true, "激活码核销尝试过于频繁");
		}
		if (path.startsWith("/api/v1/mcp/chat")
				|| "/api/v1/knowledge/query".equals(path)
				|| (path.startsWith("/api/v1/telegram/conversations/") && (path.endsWith("/draft-reply") || path.endsWith("/analyze")))
				|| (path.startsWith("/api/v1/feishu/conversations/") && (path.endsWith("/draft-reply") || path.endsWith("/analyze")))) {
			return new Rule("ai", properties.getAiPerMinute(), true, "AI 请求频率过高");
		}
		return null;
	}

	private String resolveUserOrIp(HttpServletRequest request) {
		var auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth != null && auth.getPrincipal() instanceof AuthPrincipal principal && principal.userId() != null) {
			return "u:" + principal.userId();
		}
		return "ip:" + resolveClientIp(request);
	}

	private String resolveClientIp(HttpServletRequest request) {
		if (properties.isTrustProxyHeaders()) {
			var xff = request.getHeader("X-Forwarded-For");
			if (StringUtils.hasText(xff)) {
				var first = xff.split(",")[0].strip();
				if (StringUtils.hasText(first)) {
					return first;
				}
			}
			var realIp = request.getHeader("X-Real-IP");
			if (StringUtils.hasText(realIp)) {
				return realIp.strip();
			}
		}
		var remote = request.getRemoteAddr();
		return StringUtils.hasText(remote) ? remote : "unknown";
	}

	private record Rule(String bucketPrefix, int maxPerMinute, boolean byAuthenticatedUser, String rejectMessage) {
	}
}
