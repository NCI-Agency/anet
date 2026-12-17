package mil.dds.anet.emails;

import java.lang.invoke.MethodHandles;
import java.util.List;
import java.util.Map;
import mil.dds.anet.beans.AnetEmail;
import mil.dds.anet.beans.Attachment;
import mil.dds.anet.beans.Report;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.pdf.ReportPdfRenderer;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;

public class ArchiveReportEmail extends ReportEmail {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  @Override
  public @NonNull List<SpecialAttachment> getSpecialAttachments(AnetEmail email,
      Map<String, Object> emailContext, ReportPdfRenderer pdfRenderer) {
    if (Boolean.TRUE.equals(
        ApplicationContextProvider.getDictionary().getDictionaryEntry("emailArchive.attachPdf"))) {
      final String fileName = getPdfAttachmentFileName(emailContext);
      try {
        // The PDF is the same mail template as the email body, rendered for print
        final String html = EmailTemplateRenderer.renderPdfHtml(email.getAction(), emailContext);
        @SuppressWarnings("unchecked")
        final List<Attachment> attachments = (List<Attachment>) emailContext.get("attachments");
        final byte[] pdf = pdfRenderer.renderEmail(html, attachments, pdfRenderer.contentLoader());
        return List.of(new SpecialAttachment(fileName, pdf, MediaType.APPLICATION_PDF_VALUE));
      } catch (Exception e) {
        // A PDF conversion failure is deterministic, so retrying would block the email forever;
        // the email body still contains the full report, so send it without the PDF.
        logger.error("Could not create PDF attachment {} for email #{}; sending without it",
            fileName, email.getId(), e);
      }
    }
    return super.getSpecialAttachments(email, emailContext, pdfRenderer);
  }

  private String getPdfAttachmentFileName(Map<String, Object> context) {
    final Report r = (Report) context.get("report");
    return r == null ? null : getPdfFileName(r.getUuid());
  }

  public static String getPdfFileName(String reportUuid) {
    return String.format("anet-report-%s.pdf", reportUuid);
  }
}
