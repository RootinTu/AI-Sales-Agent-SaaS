package com.yourcompany.salesagent.shared.desktop;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.ObjectMapper;

class PublicDesktopReleaseControllerTests {

	@Test
	void returnsLatestReleaseManifestWithPublicCacheHeader() throws Exception {
		var props = new DesktopReleaseProperties();
		var clock = Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), ZoneOffset.UTC);
		var service = new DesktopReleaseService(props, new ObjectMapper(), url -> """
				{
				  "version": "2.1.0",
				  "notes": "AI Sales Agent 2.1.0。\\n\\n- 支持桌面协同",
				  "pub_date": "2026-12-17T01:57:42.02Z",
				  "platforms": {
				    "windows-x86_64": {
				      "url": "https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v2.1.0/AI.Sales.Agent_2.1.0_x64-setup.exe"
				    }
				  }
				}
				""", clock);

		MockMvc mvc = MockMvcBuilders.standaloneSetup(new PublicDesktopReleaseController(service)).build();

		mvc.perform(get("/api/public/desktop/latest"))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", containsString("max-age=120")))
				.andExpect(header().string("Cache-Control", containsString("public")))
				.andExpect(jsonPath("$.version").value("2.1.0"))
				.andExpect(jsonPath("$.tag").value("desktop-v2.1.0"))
				.andExpect(jsonPath("$.channels[0].recommended").value(true))
				.andExpect(jsonPath("$.githubDownloadUrl").value(
						"https://github.com/RootinTu/AI-Sales-Agent-SaaS/releases/download/desktop-v2.1.0/AI.Sales.Agent_2.1.0_x64-setup.exe"));
	}
}
