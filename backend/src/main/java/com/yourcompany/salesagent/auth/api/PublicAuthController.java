package com.yourcompany.salesagent.auth.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;
import com.yourcompany.salesagent.auth.application.AuthService;
import com.yourcompany.salesagent.auth.security.PasswordTransportService;
import com.yourcompany.salesagent.platform.application.PlatformAccessService;

@RestController
@RequestMapping("/api/public/auth")
public class PublicAuthController {
    private final AuthService authService;
    private final PasswordTransportService passwordTransportService;
    private final PlatformAccessService platformAccessService;

    public PublicAuthController(AuthService authService, PasswordTransportService passwordTransportService) {
        this(authService, passwordTransportService, null);
    }

    @Autowired
    public PublicAuthController(
            AuthService authService,
            PasswordTransportService passwordTransportService,
            ObjectProvider<PlatformAccessService> platformAccessServiceProvider) {
        this.authService = authService;
        this.passwordTransportService = passwordTransportService;
        this.platformAccessService = platformAccessServiceProvider.getIfAvailable();
    }

	@GetMapping("/password-key")
	PasswordPublicKeyResponse passwordKey() {
		return passwordTransportService.publicKey();
	}

	@PostMapping("/login")
	AuthTokenResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest servletRequest) {
		var result = authService.login(
				request.email(),
				passwordTransportService.resolvePassword(request),
				request.rememberMe(),
				servletRequest.getHeader(HttpHeaders.USER_AGENT),
				servletRequest.getRemoteAddr());
		var isPlatformAdmin = platformAccessService != null && platformAccessService.isPlatformAdmin(result.principal());
		return AuthTokenResponse.from(result, isPlatformAdmin);
	}

	@PostMapping("/refresh")
	AuthTokenResponse refresh(@Valid @RequestBody RefreshTokenRequest request) {
		var result = authService.refresh(request.refreshToken());
		var isPlatformAdmin = platformAccessService != null && platformAccessService.isPlatformAdmin(result.principal());
		return AuthTokenResponse.from(result, isPlatformAdmin);
	}

}
