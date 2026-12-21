package mil.dds.anet.resources;

import java.security.Principal;
import java.util.UUID;
import mil.dds.anet.database.ReportDao;
import mil.dds.anet.emails.ArchiveReportEmail;
import mil.dds.anet.pdf.ReportPdfService;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.SecurityUtils;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/report")
public class ReportPdfResource {
  private final ReportDao reportDao;
  private final ReportPdfService pdfService;

  public ReportPdfResource(ReportDao reportDao, ReportPdfService pdfService) {
    this.reportDao = reportDao;
    this.pdfService = pdfService;
  }

  @GetMapping(path = "/{uuid}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
  public ResponseEntity<byte[]> download(Principal principal, @PathVariable("uuid") UUID uuid) {
    final var user = SecurityUtils.getPersonFromPrincipal(principal);
    if (DaoUtils.isNewUser(user) || Boolean.TRUE.equals(user.getPendingVerification())) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Permission denied");
    }
    // Use the same read-access filter as the report query before rendering the report's email.
    final var report = reportDao.getByUuid(uuid.toString(), user);
    if (report == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }
    final byte[] pdf = pdfService.createPdf(report);
    return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
            .filename(ArchiveReportEmail.getPdfFileName(uuid.toString())).build().toString())
        .body(pdf);
  }
}
