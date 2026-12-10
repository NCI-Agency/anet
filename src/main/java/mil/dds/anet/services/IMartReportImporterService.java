package mil.dds.anet.services;

import java.util.List;
import microsoft.exchange.webservices.data.property.complex.FileAttachment;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.config.AnetConfig.MartSubmissionMode;

public interface IMartReportImporterService {
  void processMartReport(Tenant tenant, MartSubmissionMode submissionMode,
      List<FileAttachment> attachments);
}
