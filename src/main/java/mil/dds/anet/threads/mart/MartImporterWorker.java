package mil.dds.anet.threads.mart;

import graphql.GraphQLContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import microsoft.exchange.webservices.data.core.exception.service.local.ServiceLocalException;
import microsoft.exchange.webservices.data.core.service.item.EmailMessage;
import microsoft.exchange.webservices.data.property.complex.FileAttachment;
import mil.dds.anet.beans.JobHistory;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.config.AnetConfig;
import mil.dds.anet.config.AnetConfig.MartSubmissionMode;
import mil.dds.anet.config.AnetConfig.TenantProperties;
import mil.dds.anet.config.AnetDictionary;
import mil.dds.anet.database.JobHistoryDao;
import mil.dds.anet.database.TenantDao;
import mil.dds.anet.services.IMailReceiver;
import mil.dds.anet.services.IMartReportImporterService;
import mil.dds.anet.services.IMartTransmissionLogImporterService;
import mil.dds.anet.threads.AbstractWorker;
import mil.dds.anet.utils.Utils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnExpression("not ${anet.no-workers:false} and not ${anet.mart.disabled:true}")
public class MartImporterWorker extends AbstractWorker {

  public static final String REPORT_JSON_ATTACHMENT = "mart_report.json";
  public static final String TRANSMISSION_LOG_ATTACHMENT = "mart_transmission_log.json";

  private final AnetConfig.MartExchangeConfiguration mailClientConfiguration;
  private final IMailReceiver mailReceiver;
  private final IMartReportImporterService reportImporter;
  private final IMartTransmissionLogImporterService transmissionLogImporter;
  private final TenantDao tenantDao;

  public MartImporterWorker(AnetConfig config, AnetDictionary dict, JobHistoryDao jobHistoryDao,
      IMailReceiver mailReceiver, IMartReportImporterService reportImporter,
      IMartTransmissionLogImporterService transmissionLogImporter, TenantDao tenantDao) {
    super(dict, jobHistoryDao, "MartReportImporterWorker waking up to get MART reports!");
    this.mailClientConfiguration = config.getMart();
    this.mailReceiver = mailReceiver;
    this.reportImporter = reportImporter;
    this.transmissionLogImporter = transmissionLogImporter;
    this.tenantDao = tenantDao;
  }

  @Scheduled(initialDelay = 35, fixedDelayString = "${anet.mart.mail-polling-delay-in-seconds:10}",
      timeUnit = TimeUnit.SECONDS)
  @Override
  public void run() {
    super.run();
  }

  @Override
  protected void runInternal(Instant now, JobHistory jobHistory, GraphQLContext context) {
    mailClientConfiguration.getTenants().forEach((tenantKey, tenantProperties) -> {
      // TP-42, TP-45: hold this mailbox's imports until its configuration is valid; the messages
      // stay in the mailbox
      final Tenant tenant = getReceivingTenant(tenantKey, tenantProperties);
      final MartSubmissionMode submissionMode = tenantProperties.getMartSubmissionMode();
      if (tenant == null) {
        return;
      }
      if (submissionMode == null) {
        logger.error("MART mailbox {} has no valid submissionMode (DRAFT or SUBMIT) for tenant {};"
            + " its imports are held until it is configured", tenantKey, tenant.getName());
        return;
      }
      final List<EmailMessage> messages = mailReceiver.downloadEmails(tenantProperties);
      if (!messages.isEmpty()) {
        try {
          for (final EmailMessage email : messages) {
            processEmailMessage(tenant, submissionMode, email);
          }
          // If we get here transaction was successful, post-process emails
          mailReceiver.postProcessEmails(messages);
        } catch (Exception e) {
          logger.error("Exception processing MART email messages for tenant with key={}", tenantKey,
              e);
        }
      }
    });
  }

  /**
   * @return the mailbox's receiving tenant, when it is configured, exists and is active
   */
  private Tenant getReceivingTenant(String tenantKey, TenantProperties tenantProperties) {
    final String tenantUuid = tenantProperties.getTenantUuid();
    if (Utils.isEmptyOrNull(tenantUuid)) {
      logger.error("MART mailbox {} has no tenantUuid; its imports are held until it is configured",
          tenantKey);
      return null;
    }
    final Tenant tenant = tenantDao.getByUuid(tenantUuid);
    if (tenant == null || tenant.getStatus() != WithStatus.Status.ACTIVE) {
      logger.error(
          "MART mailbox {} is configured for tenant {}, which {}; its imports are held until"
              + " this is resolved",
          tenantKey, tenantUuid, tenant == null ? "does not exist" : "is not active");
      return null;
    }
    return tenant;
  }

  private void processEmailMessage(Tenant tenant, MartSubmissionMode submissionMode,
      EmailMessage email) {
    final List<FileAttachment> attachments = new ArrayList<>();
    try {
      email.load();
      logger.debug("Processing e-mail sent on: {}", email.getDateTimeCreated());

      // Get all attachments
      for (final microsoft.exchange.webservices.data.property.complex.Attachment attachment : email
          .getAttachments()) {
        if (attachment instanceof FileAttachment fileAttachment) {
          attachments.add(fileAttachment);
        }
      }
      // Process mart report in email
      reportImporter.processMartReport(tenant, submissionMode, attachments);
      // If transmission log in email process
      attachments.stream()
          .filter(attachment -> attachment.getName().equalsIgnoreCase(TRANSMISSION_LOG_ATTACHMENT))
          .findFirst().ifPresent(attachment -> transmissionLogImporter
              .processTransmissionLog(tenant, attachment, getEmailReceivedTime(email)));
    } catch (Exception e) {
      logger.error("Could not load information from email", e);
    }
  }

  private Instant getEmailReceivedTime(EmailMessage email) {
    final Instant fallback = Instant.now();
    try {
      return email.getDateTimeReceived() != null ? email.getDateTimeReceived().toInstant()
          : fallback;
    } catch (ServiceLocalException e) {
      logger.warn("Could not determine email received time. Using current time instead.", e);
      return fallback;
    }
  }
}
