package mil.dds.anet.pdf;

import graphql.GraphQLContext;
import java.lang.invoke.MethodHandles;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.Attachment;
import mil.dds.anet.beans.Report;
import mil.dds.anet.config.AnetConfig;
import mil.dds.anet.config.AnetDictionary;
import mil.dds.anet.emails.EmailTemplateRenderer;
import mil.dds.anet.emails.ReportEmail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Creates the report PDF for the GUI export: the report's mail template (the same HTML that is
 * emailed to the archive), converted to PDF.
 */
@Service
public class ReportPdfService {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  // Embedding and converting the report's images can take significant memory per PDF. The GUI
  // export can be requested by many users at once, so limit the concurrent renders (the email
  // worker sends one email at a time and needs no limit).
  private final Semaphore renderSlots = new Semaphore(2);
  private final AnetDictionary dict;
  private final AnetConfig config;
  private final AnetObjectEngine engine;
  private final ReportPdfRenderer pdfRenderer;

  public ReportPdfService(AnetDictionary dict, AnetConfig config, AnetObjectEngine engine,
      ReportPdfRenderer pdfRenderer) {
    this.dict = dict;
    this.config = config;
    this.engine = engine;
    this.pdfRenderer = pdfRenderer;
  }

  /**
   * Create the PDF of a report. The caller must have verified that the requesting user may read the
   * report. The content is that of the report email, which any reader of the report can already
   * have sent (with the same system-user context) through "Email report".
   */
  public byte[] createPdf(Report report) {
    if (!renderSlots.tryAcquire()) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
          "PDF generation is busy. Please try again shortly.");
    }
    try {
      final GraphQLContext context = engine.getContext();
      final var action = new ReportEmail();
      action.setReport(report);
      final Map<String, Object> emailContext =
          EmailTemplateRenderer.buildTemplateContext(config, dict, context, action);
      if (emailContext == null) {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
      }
      final String html = EmailTemplateRenderer.renderPdfHtml(action, emailContext);
      @SuppressWarnings("unchecked")
      final List<Attachment> attachments = (List<Attachment>) emailContext.get("attachments");
      return pdfRenderer.renderEmail(html, attachments, pdfRenderer.contentLoader());
    } catch (ResponseStatusException e) {
      throw e;
    } catch (Exception e) {
      logger.error("Could not create PDF for report {}", report.getUuid(), e);
      throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
          "Could not generate the report PDF", e);
    } finally {
      renderSlots.release();
    }
  }
}
