package mil.dds.anet.test.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.Principal;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Report;
import mil.dds.anet.database.ReportDao;
import mil.dds.anet.pdf.ReportPdfService;
import mil.dds.anet.resources.ReportPdfResource;
import mil.dds.anet.utils.SecurityUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ReportPdfResourceTest {
  private static final String UUID = "70a9b82d-faaa-4eeb-8347-a554c1df6420";
  private final ReportDao dao = mock(ReportDao.class);
  private final ReportPdfService service = mock(ReportPdfService.class);
  private final Principal principal = () -> "test-user";
  private final Person user = new Person();
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    user.setUuid("8c526c44-33c8-4455-81f5-d751ba316e0e");
    mvc = MockMvcBuilders.standaloneSetup(new ReportPdfResource(dao, service)).build();
  }

  @Test
  void downloadsAuthenticatedPdfWithNoStore() throws Exception {
    final var report = new Report();
    final byte[] bytes = "%PDF-test".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    when(dao.getByUuid(UUID, user)).thenReturn(report);
    when(service.createPdf(report)).thenReturn(bytes);
    try (var security = mockStatic(SecurityUtils.class)) {
      security.when(() -> SecurityUtils.getPersonFromPrincipal(principal)).thenReturn(user);
      final var response = mvc.perform(get("/api/report/" + UUID + "/pdf").principal(principal))
          .andExpect(status().isOk()).andReturn().getResponse();
      assertThat(response.getContentAsByteArray()).isEqualTo(bytes);
      assertThat(response.getContentType()).isEqualTo("application/pdf");
      assertThat(response.getHeader("Cache-Control")).contains("no-store");
      assertThat(response.getHeader("Content-Disposition"))
          .isEqualTo("inline; filename=\"anet-report-" + UUID + ".pdf\"");
      verify(service).createPdf(report);
    }
  }

  @Test
  void missingAndInaccessibleReportsAreNotRendered() throws Exception {
    try (var security = mockStatic(SecurityUtils.class)) {
      security.when(() -> SecurityUtils.getPersonFromPrincipal(principal)).thenReturn(user);
      mvc.perform(get("/api/report/" + UUID + "/pdf").principal(principal))
          .andExpect(status().isNotFound());
      verify(dao).getByUuid(UUID, user);
      verifyNoInteractions(service);
    }
  }

  @Test
  void rejectsUnknownNewAndUnverifiedUsers() throws Exception {
    try (var security = mockStatic(SecurityUtils.class)) {
      mvc.perform(get("/api/report/" + UUID + "/pdf")).andExpect(status().isForbidden());
      security.when(() -> SecurityUtils.getPersonFromPrincipal(principal)).thenReturn(new Person());
      mvc.perform(get("/api/report/" + UUID + "/pdf").principal(principal))
          .andExpect(status().isForbidden());
      user.setPendingVerification(true);
      security.when(() -> SecurityUtils.getPersonFromPrincipal(principal)).thenReturn(user);
      mvc.perform(get("/api/report/" + UUID + "/pdf").principal(principal))
          .andExpect(status().isForbidden());
      verifyNoInteractions(dao, service);
    }
  }

  @Test
  void validatesUuid() throws Exception {
    when(dao.getByUuid(UUID, user)).thenReturn(new Report());
    try (var security = mockStatic(SecurityUtils.class)) {
      security.when(() -> SecurityUtils.getPersonFromPrincipal(principal)).thenReturn(user);
      mvc.perform(get("/api/report/not-a-uuid/pdf").principal(principal))
          .andExpect(status().isBadRequest());
      verifyNoInteractions(service);
    }
  }
}
