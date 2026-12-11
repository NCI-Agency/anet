import { gql } from "@apollo/client"
import API from "api"
import MembershipMoveConsequences, {
  GQL_MOVE_FIELDS,
  hasMoveConsequences,
  MembershipMovePreview
} from "components/MembershipMoveConsequences"
import Messages from "components/Messages"
import { useEffect, useState } from "react"
import { Button, Modal } from "react-bootstrap"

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

  const canApprove =
    preview && (!hasMoveConsequences(preview) || acknowledged) && !submitting

  return (
    <Modal backdrop="static" centered show={showModal} onHide={close} size="lg">
      <Modal.Header closeButton>
        <Modal.Title>
          Let {person?.name ?? "this person"} join {tenant?.name}
        </Modal.Title>
      </Modal.Header>
      <Modal.Body>
        <Messages error={error} />
        <MembershipMoveConsequences
          preview={preview}
          acknowledged={acknowledged}
          setAcknowledged={setAcknowledged}
        />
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
