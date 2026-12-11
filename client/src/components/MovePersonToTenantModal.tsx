import { gql } from "@apollo/client"
import API from "api"
import AppContext from "components/AppContext"
import MembershipMoveConsequences, {
  GQL_MOVE_FIELDS,
  hasMoveConsequences,
  MembershipMovePreview
} from "components/MembershipMoveConsequences"
import Messages from "components/Messages"
import Model from "components/Model"
import { useContext, useEffect, useState } from "react"
import { Button, Form, Modal } from "react-bootstrap"

const GQL_GET_PERSON_MOVE_PREVIEW = gql`
  query ($personUuid: String, $tenantUuid: String) {
    personMovePreview(personUuid: $personUuid, tenantUuid: $tenantUuid) {
      ${GQL_MOVE_FIELDS}
    }
  }
`
const GQL_MOVE_PERSON_TO_TENANT = gql`
  mutation ($personUuid: String, $tenantUuid: String, $acknowledgement: String) {
    movePersonToTenant(
      personUuid: $personUuid
      tenantUuid: $tenantUuid
      acknowledgement: $acknowledgement
    ) {
      ${GQL_MOVE_FIELDS}
    }
  }
`

interface MovePersonToTenantModalProps {
  person: any
  currentTenantUuid?: string
  // The destination, when it is fixed (e.g. when adding a member on the tenant page)
  tenant?: any
  showModal: boolean
  onCancel: () => void
  onSuccess: () => void
}

/**
 * Lets a platform administrator move a person, an ANET user or not, to another active tenant
 * without a request (TP-50). Shows which of the person's attachments move along with them and which
 * are unlinked from them; those consequences must be acknowledged before moving.
 */
const MovePersonToTenantModal = ({
  person,
  currentTenantUuid,
  tenant,
  showModal,
  onCancel,
  onSuccess
}: MovePersonToTenantModalProps) => {
  const { allTenants } = useContext(AppContext)
  const [selectedTenantUuid, setTenantUuid] = useState("")
  const tenantUuid = tenant?.uuid ?? selectedTenantUuid
  const [preview, setPreview] = useState<MembershipMovePreview>(null)
  const [acknowledged, setAcknowledged] = useState(false)
  const [error, setError] = useState(null)
  const [submitting, setSubmitting] = useState(false)

  const tenants = (allTenants ?? []).filter(
    t => t.status === Model.STATUS.ACTIVE && t.uuid !== currentTenantUuid
  )

  useEffect(() => {
    setPreview(null)
    setAcknowledged(false)
    setError(null)
    if (showModal && tenantUuid) {
      loadPreview()
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [showModal, person?.uuid, tenantUuid])

  const canMove =
    tenantUuid &&
    preview &&
    (!hasMoveConsequences(preview) || acknowledged) &&
    !submitting

  return (
    <Modal backdrop="static" centered show={showModal} onHide={close} size="lg">
      <Modal.Header closeButton>
        <Modal.Title>
          Move {person?.name ?? "this person"} to{" "}
          {tenant?.name ?? "another tenant"}
        </Modal.Title>
      </Modal.Header>
      <Modal.Body>
        <Messages error={error} />
        <p>
          The person moves without a request and without approval by an ANET
          administrator. A position they hold in their current tenant is
          released, and any open request to join a tenant is cleared. The move
          is recorded in their history.
          {tenant &&
            " The move happens at once; it does not wait until the tenant is saved."}
        </p>
        {!tenant && (
          <Form.Group className="mb-3" controlId="moveToTenant">
            <Form.Label>Tenant</Form.Label>
            <Form.Select
              value={tenantUuid}
              onChange={e => setTenantUuid(e.target.value)}
            >
              <option value="">Select a tenant</option>
              {tenants.map(t => (
                <option key={t.uuid} value={t.uuid}>
                  {t.name}
                </option>
              ))}
            </Form.Select>
          </Form.Group>
        )}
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
          id="movePersonToTenant"
          onClick={move}
          variant="primary"
          disabled={!canMove}
        >
          Move
        </Button>
      </Modal.Footer>
    </Modal>
  )

  function loadPreview() {
    API.query(GQL_GET_PERSON_MOVE_PREVIEW, {
      personUuid: person.uuid,
      tenantUuid
    })
      .then(data => setPreview(data?.personMovePreview))
      .catch(setError)
  }

  function move() {
    setSubmitting(true)
    setError(null)
    API.mutation(GQL_MOVE_PERSON_TO_TENANT, {
      personUuid: person.uuid,
      tenantUuid,
      acknowledgement: preview.acknowledgement
    })
      .then(() => {
        setTenantUuid("")
        setPreview(null)
        onSuccess()
      })
      .catch(err => {
        // The consequences may have changed meanwhile: show them again
        setError(err)
        setAcknowledged(false)
        loadPreview()
      })
      .finally(() => setSubmitting(false))
  }

  function close() {
    setTenantUuid("")
    setPreview(null)
    setAcknowledged(false)
    setError(null)
    onCancel()
  }
}

export default MovePersonToTenantModal
