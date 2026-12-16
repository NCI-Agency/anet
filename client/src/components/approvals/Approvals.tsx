import AppContext from "components/AppContext"
import ApprovalSteps from "components/approvals/ApprovalSteps"
import Fieldset from "components/Fieldset"
import { useContext, useState } from "react"
import { Button } from "react-bootstrap"
import Settings from "settings"
import EditApprovalsModal from "./EditApprovalsModal"

interface ApprovalStepsEditProps {
  id: string
  title: string
  restrictedApprovalLabel?: string
  approvalSteps: any[]
  canEdit: boolean
  editLabel: string
  showModal?: boolean
  relatedObject: any
  objectType: "Location" | "Organization" | "Task"
  isOwnRecord: boolean
  onClick: (...args: unknown[]) => unknown
  onCancel: (...args: unknown[]) => unknown
  onSuccess: (...args: unknown[]) => unknown
  fieldName: string
  addButtonLabel: string
  approversFilters: any
}

const ApprovalStepsEdit = ({
  id,
  title,
  restrictedApprovalLabel,
  approvalSteps,
  canEdit,
  editLabel,
  showModal,
  relatedObject,
  objectType,
  isOwnRecord,
  onClick,
  onCancel,
  onSuccess,
  fieldName,
  addButtonLabel,
  approversFilters
}: ApprovalStepsEditProps) => (
  <Fieldset
    id={id}
    title={title}
    action={
      canEdit && (
        <Button onClick={onClick} variant="outline-secondary">
          {editLabel}
        </Button>
      )
    }
  >
    <ApprovalSteps
      approvalSteps={approvalSteps}
      restrictedApprovalLabel={restrictedApprovalLabel}
    />
    {canEdit && (
      <EditApprovalsModal
        relatedObject={relatedObject}
        objectType={objectType}
        isOwnRecord={isOwnRecord}
        showModal={showModal}
        onCancel={onCancel}
        onSuccess={onSuccess}
        fieldName={fieldName}
        title={title}
        addButtonLabel={addButtonLabel}
        restrictedApprovalLabel={restrictedApprovalLabel}
        approversFilters={approversFilters}
      />
    )}
  </Fieldset>
)

interface ApprovalsProps {
  restrictedApprovalLabel?: string
  relatedObject: any
  objectType: "Location" | "Organization" | "Task"
  canEdit: boolean
  refetch: (...args: unknown[]) => unknown
}

const Approvals = ({
  restrictedApprovalLabel,
  relatedObject,
  objectType,
  canEdit,
  refetch
}: ApprovalsProps) => {
  const { currentUser } = useContext(AppContext)
  const [showPlanningApprovalsModal, setShowPlanningApprovalsModal] =
    useState(false)
  const [showReportApprovalsModal, setShowReportApprovalsModal] =
    useState(false)

  // On a record of another tenant, administrators can set the rules of their own tenant
  const actingTenant = currentUser?.currentTenant
  const isOwnRecord =
    !!actingTenant?.uuid &&
    relatedObject.ownerTenant?.uuid === actingTenant.uuid
  const canEditRules = isOwnRecord
    ? canEdit
    : !!actingTenant?.uuid && currentUser.isAdmin()

  const approversFilters = {
    allPositions: {
      label: "All positions",
      queryVars: {
        matchPersonName: true
      }
    }
  }
  if (currentUser.position) {
    approversFilters.myColleagues = {
      label: "My colleagues",
      queryVars: {
        matchPersonName: true,
        organizationUuid: currentUser.position?.organization?.uuid
      }
    }
  }

  return (
    <div>
      {!isOwnRecord && actingTenant && (
        <div id="approvals-of-tenant" className="text-muted mb-2">
          This {getObjectLabel()} belongs to another tenant. The approval rules
          shown here are those of {actingTenant.name}; they apply to its reports
          only.
        </div>
      )}
      <ApprovalStepsEdit
        id="planningApprovals"
        title="Engagement planning approval process"
        restrictedApprovalLabel={restrictedApprovalLabel}
        approvalSteps={relatedObject.planningApprovalSteps}
        canEdit={canEditRules}
        editLabel="Edit Engagement planning approvals"
        showModal={showPlanningApprovalsModal}
        relatedObject={relatedObject}
        objectType={objectType}
        isOwnRecord={isOwnRecord}
        onClick={() => setShowPlanningApprovalsModal(true)}
        onCancel={() => setShowPlanningApprovalsModal(false)}
        onSuccess={() => {
          setShowPlanningApprovalsModal(false)
          refetch()
        }}
        fieldName="planningApprovalSteps"
        addButtonLabel="Add a Planning Approval Step"
        approversFilters={approversFilters}
      />
      <ApprovalStepsEdit
        id="approvals"
        title="Report publication approval process"
        restrictedApprovalLabel={restrictedApprovalLabel}
        approvalSteps={relatedObject.approvalSteps}
        canEdit={canEditRules}
        editLabel="Edit Report publication approvals"
        showModal={showReportApprovalsModal}
        relatedObject={relatedObject}
        objectType={objectType}
        isOwnRecord={isOwnRecord}
        onClick={() => setShowReportApprovalsModal(true)}
        onCancel={() => setShowReportApprovalsModal(false)}
        onSuccess={() => {
          setShowReportApprovalsModal(false)
          refetch()
        }}
        fieldName="approvalSteps"
        addButtonLabel="Add a Publication Approval Step"
        approversFilters={approversFilters}
      />
    </div>
  )

  function getObjectLabel() {
    return objectType === "Task"
      ? Settings.fields.task.shortLabel.toLowerCase()
      : objectType.toLowerCase()
  }
}

export default Approvals
