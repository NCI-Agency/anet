import { gql } from "@apollo/client"
import API from "api"
import ApprovalsDefinition from "components/approvals/ApprovalsDefinition"
import { MessagesWithConflict } from "components/Messages"
import { Form, Formik } from "formik"
import { Location, Organization, Task } from "models"
import { useState } from "react"
import { Button, Modal } from "react-bootstrap"

const GQL_UPDATE_LOCATION = gql`
  mutation ($location: LocationInput!, $force: Boolean) {
    updateLocation(location: $location, force: $force)
  }
`
const GQL_UPDATE_ORGANIZATION = gql`
  mutation ($organization: OrganizationInput!, $force: Boolean) {
    updateOrganization(organization: $organization, force: $force)
  }
`
const GQL_UPDATE_TASK = gql`
  mutation ($task: TaskInput!, $force: Boolean) {
    updateTask(task: $task, force: $force)
  }
`
// Sets the approval rules of the user's own tenant on a record, without changing the record
const GQL_UPDATE_APPROVAL_STEPS = gql`
  mutation (
    $relatedObjectType: String
    $relatedObjectUuid: String
    $planningApprovalSteps: [ApprovalStepInput]
    $approvalSteps: [ApprovalStepInput]
  ) {
    updateApprovalSteps(
      relatedObjectType: $relatedObjectType
      relatedObjectUuid: $relatedObjectUuid
      planningApprovalSteps: $planningApprovalSteps
      approvalSteps: $approvalSteps
    )
  }
`

interface EditApprovalsModalProps {
  relatedObject: any
  objectType: "Location" | "Organization" | "Task"
  isOwnRecord: boolean
  showModal?: boolean
  onCancel: (...args: unknown[]) => unknown
  onSuccess: (...args: unknown[]) => unknown
  fieldName: string
  title: string
  addButtonLabel: string
  restrictedApprovalLabel?: string
  approversFilters: any
}

const EditApprovalsModal = ({
  relatedObject,
  objectType,
  isOwnRecord,
  showModal,
  onCancel,
  onSuccess,
  fieldName,
  title,
  addButtonLabel,
  restrictedApprovalLabel,
  approversFilters
}: EditApprovalsModalProps) => {
  const [error, setError] = useState(null)

  return (
    <Formik
      enableReinitialize
      onSubmit={onSubmit}
      initialValues={{
        [fieldName]: relatedObject[fieldName] || []
      }}
    >
      {({
        values,
        setFieldValue,
        setFieldTouched,
        resetForm,
        setSubmitting,
        submitForm
      }) => (
        <Modal
          backdrop="static"
          show={showModal}
          onHide={() => close(setFieldValue)}
          size="xl"
          centered
        >
          <Modal.Header closeButton>
            <Modal.Title>Edit {title}</Modal.Title>
          </Modal.Header>
          <Modal.Body>
            <MessagesWithConflict
              error={error}
              objectType={objectType}
              onCancel={() => close(setFieldValue)}
              onConfirm={() => {
                resetForm({ values, isSubmitting: true })
                onSubmit(values, { resetForm, setSubmitting }, true)
              }}
            />
            <Form className="form-horizontal">
              <ApprovalsDefinition
                fieldName={fieldName}
                values={values}
                addButtonLabel={addButtonLabel}
                restrictedApprovalLabel={restrictedApprovalLabel}
                setFieldValue={setFieldValue}
                setFieldTouched={setFieldTouched}
                approversFilters={approversFilters}
                suppressRightColumn
              />
            </Form>
          </Modal.Body>
          <Modal.Footer>
            <Button
              onClick={() => close(setFieldValue)}
              variant="outline-secondary"
            >
              Cancel
            </Button>
            <Button onClick={submitForm} variant="primary">
              Save
            </Button>
          </Modal.Footer>
        </Modal>
      )}
    </Formik>
  )

  function close(setFieldValue) {
    // Reset state before closing (cancel)
    setError(null)
    setFieldValue(fieldName, relatedObject[fieldName] || [])
    onCancel()
  }

  async function onSubmit(values, form, force) {
    try {
      await save(values, form, force)
      setError(null)
      onSuccess()
    } catch (error) {
      form.setSubmitting(false)
      setError(error)
    }
  }

  function save(values, form, force) {
    if (!isOwnRecord) {
      return API.mutation(GQL_UPDATE_APPROVAL_STEPS, {
        relatedObjectType: relatedObject.constructor.relatedObjectType,
        relatedObjectUuid: relatedObject.uuid,
        [fieldName]: values[fieldName]
      })
    }
    const updatedObject = {
      ...relatedObject,
      [fieldName]: values[fieldName]
    }
    let mutation, filterFunction, inputKey, excludeFields

    switch (objectType) {
      case "Location":
        mutation = GQL_UPDATE_LOCATION
        filterFunction = Location.filterClientSideFields
        inputKey = "location"
        excludeFields = []
        break
      case "Organization":
        mutation = GQL_UPDATE_ORGANIZATION
        filterFunction = Organization.filterClientSideFields
        inputKey = "organization"
        excludeFields = []
        break
      case "Task":
        mutation = GQL_UPDATE_TASK
        filterFunction = Task.filterClientSideFields
        inputKey = "task"
        excludeFields = ["childrenTasks", "descendantTasks"]
        break
      default:
        return
    }

    const input = filterFunction(updatedObject, ...excludeFields)
    const variables = { [inputKey]: input, force }
    return API.mutation(mutation, variables)
  }
}

export default EditApprovalsModal
