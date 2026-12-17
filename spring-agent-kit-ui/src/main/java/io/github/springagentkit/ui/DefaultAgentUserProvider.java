package io.github.springagentkit.ui;

import java.security.SecureRandom;
import java.util.HexFormat;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

final class DefaultAgentUserProvider implements AgentUserProvider {

	private static final int MAX_AGE_SECONDS = 30 * 24 * 60 * 60;
	private static final SecureRandom RANDOM = new SecureRandom();

	private final AgentUiProperties properties;
	private final HttpServletResponse response;

	DefaultAgentUserProvider(AgentUiProperties properties, HttpServletResponse response) {
		this.properties = properties;
		this.response = response;
	}

	@Override
	public String currentUser(HttpServletRequest request) {
		var principal = request.getUserPrincipal();
		if (principal != null) {
			return principal.getName();
		}
		String path = request.getContextPath() + properties.getNormalizedPath();
		String name = "SAK_" + SessionStore.Db.ownerKey(path).substring(0, 16);
		Cookie[] cookies = request.getCookies();
		if (cookies != null) {
			for (Cookie cookie : cookies) {
				if (name.equals(cookie.getName()) && cookie.getValue().matches("[0-9a-f]{64}")) {
					return anonymous(path, cookie.getValue());
				}
			}
		}

		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		String token = HexFormat.of().formatHex(bytes);
		Cookie cookie = new Cookie(name, token);
		cookie.setHttpOnly(true);
		cookie.setSecure(request.isSecure());
		cookie.setAttribute("SameSite", "Lax");
		cookie.setPath(path);
		cookie.setMaxAge(MAX_AGE_SECONDS);
		response.addCookie(cookie);
		return anonymous(path, token);
	}

	private static String anonymous(String path, String token) {
		return "anon:" + SessionStore.Db.ownerKey(path + ":" + token);
	}

}
