import { Form } from "react-bootstrap"

export const GQL_MOVE_FIELDS = `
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

interface AttachmentUse {
  attachmentUuid: string
  attachmentCaption?: string
  avatar: boolean
}

export interface MembershipMovePreview {
  acknowledgement: string
  transfers: AttachmentUse[]
  detachments: AttachmentUse[]
}

export const hasMoveConsequences = (preview: MembershipMovePreview) =>
  !!preview && !!(preview.transfers.length || preview.detachments.length)

interface MembershipMoveConsequencesProps {
  preview: MembershipMovePreview
  acknowledged: boolean
  setAcknowledged: (acknowledged: boolean) => void
}

/**
 * Shows which of a person's attachments move along with them to another tenant and which are
 * unlinked from them (TP-11); those consequences must be acknowledged before the move.
 */
const MembershipMoveConsequences = ({
  preview,
  acknowledged,
  setAcknowledged
}: MembershipMoveConsequencesProps) => {
  if (!preview) {
    return null
  }
  if (!hasMoveConsequences(preview)) {
    return <p>Nothing else changes when they join.</p>
  }
  return (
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
}

export default MembershipMoveConsequences
