import { gql } from "@apollo/client"
import API from "api"
import Messages from "components/Messages"
import { useEffect, useState } from "react"
import { Button, Form, Modal } from "react-bootstrap"

const GQL_MOVE_FIELDS = `
  acknowledgement
  transfers {
    attachmentUuid
    attachmentCaption
    avatar
  }
  detachments {
    attachmentUuid
    attachmentCaption
    avatar
  }
`
const GQL_GET_MEMBERSHIP_MOVE_PREVIEW = gql`
  query ($personUuid: String, $tenantUuid: String) {
    membershipMovePreview(personUuid: $personUuid, tenantUuid: $tenantUuid) {
      ${GQL_MOVE_FIELDS}
    }
  }
`
const GQL_APPROVE_TENANT_ACCESS_REQUEST = gql`
  mutation ($personUuid: String, $tenantUuid: String, $acknowledgement: String) {
    approveTenantAccessRequest(
      personUuid: $personUuid
      tenantUuid: $tenantUuid
      acknowledgement: $acknowledgement
    ) {
      ${GQL_MOVE_FIELDS}
    }
  }
`

interface AttachmentUse {
  attachmentUuid: string
  attachmentCaption?: string
  avatar: boolean
}

interface MembershipMovePreview {
  acknowledgement: string
  transfers: AttachmentUse[]
  detachments: AttachmentUse[]
}

interface ApproveAccessRequestModalProps {
  person: any
  tenant: any
  showModal: boolean
  onCancel: () => void
  onSuccess: () => void
}

/**
 * Lets the destination tenant's administrator accept a person's request to join the tenant. Shows
 * which of the person's attachments move along with them and which are unlinked from them; those
 * consequences must be acknowledged before approving.
 */
const ApproveAccessRequestModal = ({
  person,
  tenant,
  showModal,
  onCancel,
  onSuccess
}: ApproveAccessRequestModalProps) => {
  const [preview, setPreview] = useState<MembershipMovePreview>(null)
  const [acknowledged, setAcknowledged] = useState(false)
  const [error, setError] = useState(null)
  const [submitting, setSubmitting] = useState(false)

  useEffect(() => {
    if (showModal) {
      loadPreview()
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [showModal, person?.uuid, tenant?.uuid])

  const hasConsequences =
    preview && (preview.transfers.length || preview.detachments.length)
  const canApprove =
    preview && (!hasConsequences || acknowledged) && !submitting

  return (
    <Modal backdrop="static" centered show={showModal} onHide={close} size="lg">
      <Modal.Header closeButton>
        <Modal.Title>
          Let {person?.name ?? "this person"} join {tenant?.name}
        </Modal.Title>
      </Modal.Header>
      <Modal.Body>
        <Messages error={error} />
        {preview && !hasConsequences && (
          <p>Nothing else changes when they join.</p>
        )}
        {hasConsequences && (
          <div className="alert alert-warning" id="membershipMoveConsequences">
            {renderUses(
              preview.transfers,
              "These attachments are used only by this person and move along to the new tenant:"
            )}
            {renderUses(
              preview.detachments,
              "These attachments are also used elsewhere; they stay with their tenant and are unlinked from this person:"
            )}
            <Form.Check
              id="membershipMoveAcknowledge"
              type="checkbox"
              label="I understand these changes"
              checked={acknowledged}
              onChange={e => setAcknowledged(e.target.checked)}
            />
          </div>
        )}
      </Modal.Body>
      <Modal.Footer className="justify-content-between">
        <Button onClick={close} variant="outline-secondary">
          Cancel
        </Button>
        <Button
          id="approveAccessRequest"
          onClick={approve}
          variant="primary"
          disabled={!canApprove}
        >
          Approve
        </Button>
      </Modal.Footer>
    </Modal>
  )

  function renderUses(uses: AttachmentUse[], title: string) {
    if (!uses.length) {
      return null
    }
    return (
      <>
        {title}
        <ul>
          {uses.map(use => (
            <li key={`${use.avatar}:${use.attachmentUuid}`}>
              {use.attachmentCaption || use.attachmentUuid}
              {use.avatar ? " (avatar)" : ""}
            </li>
          ))}
        </ul>
      </>
    )
  }

  function loadPreview() {
    setPreview(null)
    setAcknowledged(false)
    API.query(GQL_GET_MEMBERSHIP_MOVE_PREVIEW, {
      personUuid: person.uuid,
      tenantUuid: tenant.uuid
    })
      .then(data => setPreview(data?.membershipMovePreview))
      .catch(setError)
  }

  function approve() {
    setSubmitting(true)
    setError(null)
    API.mutation(GQL_APPROVE_TENANT_ACCESS_REQUEST, {
      personUuid: person.uuid,
      tenantUuid: tenant.uuid,
      acknowledgement: preview.acknowledgement
    })
      .then(() => {
        setPreview(null)
        onSuccess()
      })
      .catch(err => {
        // The consequences may have changed meanwhile: show them again
        setError(err)
        loadPreview()
      })
      .finally(() => setSubmitting(false))
  }

  function close() {
    setPreview(null)
    setAcknowledged(false)
    setError(null)
    onCancel()
  }
}

export default ApproveAccessRequestModal
