package mil.dds.anet.pdf;

import graphql.GraphQLContext;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.Attachment;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Report;
import mil.dds.anet.config.AnetConfig;
import mil.dds.anet.config.AnetDictionary;
import mil.dds.anet.emails.EmailTemplateRenderer;
import mil.dds.anet.emails.ReportEmail;
import mil.dds.anet.utils.BatchingUtils;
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
  private static final Logger logger = LoggerFactory.getLogger(ReportPdfService.class);

  private final Semaphore renderSlots = new Semaphore(2);
  private final AnetDictionary dict;
  private final AnetConfig config;
  private final AnetObjectEngine engine;
  private final ReportPdfRenderer renderer;

  public ReportPdfService(AnetDictionary dict, AnetConfig config, AnetObjectEngine engine,
      ReportPdfRenderer renderer) {
    this.dict = dict;
    this.config = config;
    this.engine = engine;
    this.renderer = renderer;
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
    // A fresh registry per export: no cross-request cache, no thread leak.
    final BatchingUtils batching = new BatchingUtils(engine, false, true);
    try {
      final GraphQLContext context = GraphQLContext.of(Map.of("principal", Person.SYSTEM_USER,
          "dataLoaderRegistry", batching.getDataLoaderRegistry()));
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
      return renderer.renderEmail(html, attachments,
          ReportPdfRenderer.contentLoader(engine.getAttachmentDao()));
    } catch (ResponseStatusException e) {
      throw e;
    } catch (Exception e) {
      logger.error("Could not create PDF for report {}", report.getUuid(), e);
      throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
          "Could not generate the report PDF", e);
    } finally {
      batching.shutdown();
      renderSlots.release();
    }
  }
}
