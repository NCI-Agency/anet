import { gql } from "@apollo/client"
import API from "api"
import AppContext from "components/AppContext"
import Messages from "components/Messages"
import { useContext, useEffect, useState } from "react"
import { Button, Form, Modal } from "react-bootstrap"

const GQL_GET_OWNER_TENANT = gql`
  query ($uuid: String) {
    organization(uuid: $uuid) {
      uuid
      ownerTenant {
        uuid
        name
      }
    }
  }
`
const GQL_PREVIEW_FIELDS = `
  blockers
  acknowledgement
  transfers {
    attachmentUuid
    attachmentCaption
    relatedObjectType
    relatedObjectUuid
    avatar
  }
  detachments {
    attachmentUuid
    attachmentCaption
    relatedObjectType
    relatedObjectUuid
    avatar
  }
`
const GQL_GET_TRANSFER_PREVIEW = gql`
  query ($uuid: String, $tenantUuid: String) {
    organizationTransferPreview(uuid: $uuid, tenantUuid: $tenantUuid) {
      ${GQL_PREVIEW_FIELDS}
    }
  }
`
const GQL_TRANSFER_ORGANIZATION = gql`
  mutation ($uuid: String, $tenantUuid: String, $acknowledgement: String) {
    transferOrganization(
      uuid: $uuid
      tenantUuid: $tenantUuid
      acknowledgement: $acknowledgement
    ) {
      ${GQL_PREVIEW_FIELDS}
    }
  }
`

interface AttachmentUse {
  attachmentUuid: string
  attachmentCaption?: string
  relatedObjectType: string
  relatedObjectUuid: string
  avatar: boolean
}

interface TransferPreview {
  blockers: string[]
  acknowledgement: string
  transfers: AttachmentUse[]
  detachments: AttachmentUse[]
}

interface TransferOrganizationModalProps {
  organization: any
  showModal: boolean
  onCancel: () => void
  onSuccess: () => void
}

/**
 * Lets a platform administrator transfer an organization, with its positions, to another tenant.
 * Shows what blocks the transfer, which attachments move along, and which attachment links and
 * avatars it removes; those must be acknowledged before transferring.
 */
const TransferOrganizationModal = ({
  organization,
  showModal,
  onCancel,
  onSuccess
}: TransferOrganizationModalProps) => {
  const { allTenants } = useContext(AppContext)
  const [ownerTenant, setOwnerTenant] = useState(null)
  const [tenantUuid, setTenantUuid] = useState("")
  const [preview, setPreview] = useState<TransferPreview>(null)
  const [acknowledged, setAcknowledged] = useState(false)
  const [error, setError] = useState(null)
  const [submitting, setSubmitting] = useState(false)

  useEffect(() => {
    if (showModal) {
      API.query(GQL_GET_OWNER_TENANT, { uuid: organization.uuid })
        .then(data => setOwnerTenant(data?.organization?.ownerTenant))
        .catch(setError)
    }
  }, [showModal, organization.uuid])

  const destinations = (allTenants ?? []).filter(
    tenant => tenant.status === "ACTIVE" && tenant.uuid !== ownerTenant?.uuid
  )
  const canTransfer =
    preview &&
    !preview.blockers.length &&
    (!hasConsequences(preview) || acknowledged) &&
    !submitting

  return (
    <Modal backdrop="static" centered show={showModal} onHide={close} size="lg">
      <Modal.Header closeButton>
        <Modal.Title>
          Transfer {organization.shortName} to another tenant
        </Modal.Title>
      </Modal.Header>
      <Modal.Body>
        <Messages error={error} />
        <p>
          Currently owned by <b>{ownerTenant?.name ?? "…"}</b>. Its positions
          move with it; its sub-organizations keep their owner.
        </p>
        <Form.Group controlId="transferTenant" className="mb-3">
          <Form.Label>Destination tenant</Form.Label>
          <Form.Select
            value={tenantUuid}
            onChange={e => selectTenant(e.target.value)}
          >
            <option value="">Select a tenant</option>
            {destinations.map(tenant => (
              <option key={tenant.uuid} value={tenant.uuid}>
                {tenant.name}
              </option>
            ))}
          </Form.Select>
        </Form.Group>
        {preview && renderPreview(preview)}
      </Modal.Body>
      <Modal.Footer className="justify-content-between">
        <Button onClick={close} variant="outline-secondary">
          Cancel
        </Button>
        <Button
          id="transferOrganization"
          onClick={transfer}
          variant="danger"
          disabled={!canTransfer}
        >
          Transfer
        </Button>
      </Modal.Footer>
    </Modal>
  )

  function renderPreview(preview: TransferPreview) {
    if (preview.blockers.length) {
      return (
        <div className="alert alert-danger" id="transferBlockers">
          The organization cannot be transferred:
          <ul className="mb-0">
            {preview.blockers.map(blocker => (
              <li key={blocker}>{blocker}</li>
            ))}
          </ul>
        </div>
      )
    }
    if (!hasConsequences(preview)) {
      return <p>Nothing else changes with this transfer.</p>
    }
    return (
      <div className="alert alert-warning" id="transferConsequences">
        {renderUses(
          preview.transfers,
          "These attachments are used only here and move along to the new tenant:"
        )}
        {renderUses(
          preview.detachments,
          "These attachments are also used elsewhere; they stay with their tenant and their use here is removed:"
        )}
        <Form.Check
          id="transferAcknowledge"
          type="checkbox"
          label="I understand these changes"
          checked={acknowledged}
          onChange={e => setAcknowledged(e.target.checked)}
        />
      </div>
    )
  }

  function renderUses(uses: AttachmentUse[], title: string) {
    if (!uses.length) {
      return null
    }
    return (
      <>
        {title}
        <ul>
          {uses.map(use => (
            <li
              key={`${use.avatar}:${use.relatedObjectUuid}:${use.attachmentUuid}`}
            >
              {use.attachmentCaption || use.attachmentUuid} (
              {use.avatar ? "avatar" : "attachment"} of{" "}
              {use.relatedObjectType === "positions"
                ? "a position"
                : "the organization"}
              )
            </li>
          ))}
        </ul>
      </>
    )
  }

  function hasConsequences(preview: TransferPreview) {
    return preview.transfers.length > 0 || preview.detachments.length > 0
  }

  function loadPreview(uuid: string) {
    setPreview(null)
    setAcknowledged(false)
    if (!uuid) {
      return
    }
    API.query(GQL_GET_TRANSFER_PREVIEW, {
      uuid: organization.uuid,
      tenantUuid: uuid
    })
      .then(data => setPreview(data?.organizationTransferPreview))
      .catch(setError)
  }

  function selectTenant(uuid: string) {
    setError(null)
    setTenantUuid(uuid)
    loadPreview(uuid)
  }

  function transfer() {
    setSubmitting(true)
    setError(null)
    API.mutation(GQL_TRANSFER_ORGANIZATION, {
      uuid: organization.uuid,
      tenantUuid,
      acknowledgement: preview.acknowledgement
    })
      .then(() => {
        reset()
        onSuccess()
      })
      .catch(err => {
        // The consequences may have changed meanwhile: show them again
        setError(err)
        loadPreview(tenantUuid)
      })
      .finally(() => setSubmitting(false))
  }

  function reset() {
    setTenantUuid("")
    setPreview(null)
    setAcknowledged(false)
    setError(null)
  }

  function close() {
    reset()
    onCancel()
  }
}

export default TransferOrganizationModal
