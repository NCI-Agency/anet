package mil.dds.anet.services;

import java.time.Instant;
import microsoft.exchange.webservices.data.property.complex.FileAttachment;
import mil.dds.anet.beans.Tenant;

public interface IMartTransmissionLogImporterService {
  void processTransmissionLog(Tenant tenant, FileAttachment attachment, Instant emailReceivedDate);
}
