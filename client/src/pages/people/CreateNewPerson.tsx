import { initInvisibleFields } from "components/CustomFields"
import { mapPageDispatchersToProps } from "components/Page"
import { Person } from "models"
import PersonForm from "pages/people/Form"
import { legacy_connect as connect } from "react-redux"
import { toast } from "react-toastify"
import Settings from "settings"

interface CreateNewPersonProps {
  newPerson?: any
  reportPeople: Person[]
  updateReportPeople: (
    setFieldValue: (...args: unknown[]) => unknown,
    setFieldTouched: (...args: unknown[]) => unknown,
    field: string,
    people: Person[]
  ) => void
  setFieldTouched: (...args: unknown[]) => unknown
  setFieldValue: (...args: unknown[]) => unknown
  setDoReset: (...args: unknown[]) => unknown
}

const CreateNewPerson = ({
  newPerson,
  reportPeople,
  updateReportPeople,
  setFieldTouched,
  setFieldValue,
  setDoReset
}: CreateNewPersonProps) => {
  const person = new Person({
    givenName: newPerson?.givenName ?? "",
    familyName: newPerson?.familyName ?? "",
    rank: newPerson?.rank ?? "",
    country: newPerson?.nationality ? { name: newPerson.nationality } : null
  })

  // mutates the object
  initInvisibleFields(person, Settings.fields.person.customFields)
  return (
    <PersonForm
      initialValues={person}
      title="Create a new Person"
      afterSaveActions={(newPerson: Person) => {
        updateReportPeople(setFieldValue, setFieldTouched, "reportPeople", [
          ...reportPeople,
          newPerson
        ])
        setDoReset(true)
        toast.success("The person has been saved")
      }}
      afterCancelActions={() => {
        setDoReset(true)
      }}
    />
  )
}

export default connect(null, mapPageDispatchersToProps)(CreateNewPerson)
