import {
  gqlAllPersonFields,
  gqlContactEmailAddressesFields,
  gqlEntityAvatarFields,
  gqlEntityFieldsMap,
  gqlPreviousPositionsFields,
  gqlUsersFields
} from "constants/GraphQLDefinitions"
import { gql } from "@apollo/client"
import API from "api"
import AppContext from "components/AppContext"
import EntityAvatarDisplay from "components/avatar/EntityAvatarDisplay"
import CountryDisplay from "components/CountryDisplay"
import DictionaryField from "components/DictionaryField"
import EmailAddressTable from "components/EmailAddressTable"
import { PreviewField } from "components/FieldHelper"
import LinkTo from "components/LinkTo"
import { DEFAULT_CUSTOM_FIELDS_PARENT } from "components/Model"
import PhoneNumberTable from "components/PhoneNumberTable"
import PositionsTable from "components/PositionsTable"
import { PreviewTitle } from "components/previews/PreviewTitle"
import PreviousPositions from "components/PreviousPositions"
import RichTextEditor from "components/RichTextEditor"
import UserTable from "components/UserTable"
import { Person, Position } from "models"
import moment from "moment"
import { useContext } from "react"
import { Col, Row, Table } from "react-bootstrap"
import Settings from "settings"
import utils from "utils"

const GQL_GET_PERSON = gql`
  query ($uuid: String!) {
    person(uuid: $uuid) {
      ${gqlAllPersonFields}
      ${gqlContactEmailAddressesFields}
      ${gqlEntityAvatarFields}
      ${gqlUsersFields}
      country {
        ${gqlEntityFieldsMap.Location}
      }
      position {
        ${gqlEntityFieldsMap.Position}
        organization {
          ${gqlEntityFieldsMap.Organization}
        }
        associatedPositions {
          ${gqlEntityFieldsMap.Position}
          person {
            ${gqlEntityFieldsMap.Person}
          }
          organization {
            ${gqlEntityFieldsMap.Organization}
          }
        }
      }
      additionalPositions {
        ${gqlEntityFieldsMap.Position}
        organization {
          ${gqlEntityFieldsMap.Organization}
        }
      }
      previousPositions {
        ${gqlPreviousPositionsFields}
        position {
          ${gqlEntityFieldsMap.Position}
        }
      }
      tenant {
        ${gqlEntityFieldsMap.Tenant}
      }
    }
  }
`

interface PersonPreviewProps {
  className?: string
  uuid?: string
}

const PersonPreview = ({ className, uuid }: PersonPreviewProps) => {
  const { currentUser } = useContext(AppContext)

  const { data, error } = API.useApiQuery(GQL_GET_PERSON, {
    uuid
  })

  if (!data) {
    if (error) {
      return <p>Could not load the preview</p>
    }
    return null
  }

  data.person[DEFAULT_CUSTOM_FIELDS_PARENT] = utils.parseJsonSafe(
    data.person.customFields
  )

  const person = new Person(data.person ? data.person : {})

  // The position for this person's counterparts
  const position = person.position

  const isAdmin = currentUser?.isAdmin()
  const hasPosition = position?.uuid

  return (
    <div className={`${className} preview-content-scroll`}>
      <PreviewTitle title={Person.toString(person)} status={person.status} />
      <div className="preview-section">
        <Row>
          <Col>
            <div className="text-center">
              <EntityAvatarDisplay
                avatar={person.entityAvatar}
                defaultAvatar={Person.relatedObjectType}
              />
            </div>

            <DictionaryField
              wrappedComponent={PreviewField}
              dictProps={Settings.fields.person.rank}
              value={person.rank}
            />

            {isAdmin && (
              <>
                <DictionaryField
                  wrappedComponent={PreviewField}
                  dictProps={Settings.fields.person.user}
                  value={utils.formatBoolean(person.user)}
                />
                <DictionaryField
                  wrappedComponent={PreviewField}
                  dictProps={Settings.fields.person.users}
                  value={
                    <UserTable
                      label={Settings.fields.person.users.label}
                      users={person.users}
                    />
                  }
                />
              </>
            )}

            {person.user && (
              <DictionaryField
                wrappedComponent={PreviewField}
                dictProps={Settings.fields.person.tenant}
                value={person.tenant?.name}
              />
            )}

            <DictionaryField
              wrappedComponent={PreviewField}
              dictProps={Settings.fields.person.status}
              value={Person.humanNameOfStatus(person.status)}
            />
          </Col>
          <Col>
            <DictionaryField
              wrappedComponent={PreviewField}
              dictProps={Settings.fields.person.phoneNumber}
              value={
                <PhoneNumberTable
                  label={Settings.fields.person.phoneNumber.label}
                  phoneNumber={Person.getAllPhoneNumbers(person)}
                />
              }
            />

            <DictionaryField
              wrappedComponent={PreviewField}
              dictProps={Settings.fields.person.emailAddresses}
              value={
                <EmailAddressTable
                  label={Settings.fields.person.emailAddresses.label}
                  emailAddresses={person.emailAddresses}
                />
              }
            />

            <DictionaryField
              wrappedComponent={PreviewField}
              dictProps={Settings.fields.person.country}
              value={
                <CountryDisplay
                  country={person.country}
                  obsoleteCountry={person.obsoleteCountry}
                />
              }
            />

            <DictionaryField
              wrappedComponent={PreviewField}
              dictProps={Settings.fields.person.code}
              value={person.code}
            />

            <DictionaryField
              wrappedComponent={PreviewField}
              dictProps={Settings.fields.person.gender}
              value={person.gender}
            />

            <DictionaryField
              wrappedComponent={PreviewField}
              dictProps={Settings.fields.person.endOfTourDate}
              value={
                person.endOfTourDate &&
                moment(person.endOfTourDate).format(
                  Settings.dateFormats.forms.displayShort.date
                )
              }
            />
          </Col>
        </Row>

        <div className="preview-field-label">
          {Settings.fields.person.biography?.label}
        </div>
        <div className="preview-field-value">
          <RichTextEditor readOnly value={person.biography} />
        </div>
        {person.tenantProfile?.biography && (
          <>
            <div className="preview-field-label">
              {Settings.fields.person.biography?.label} (tenant profile)
            </div>
            <div className="preview-field-value">
              <RichTextEditor readOnly value={person.tenantProfile.biography} />
            </div>
          </>
        )}
      </div>
      <h4>{Settings.fields.person.position?.label}</h4>
      <div className="preview-section">
        <div
          id="current-position"
          className={!position || !position.uuid ? "warning" : undefined}
        >
          {hasPosition
            ? renderCurrentPosition(position)
            : renderPositionBlankSlate(person)}
        </div>
      </div>
      <h4>{Settings.fields.person.additionalPositions?.label}</h4>
      <div className="preview-section">
        <PositionsTable
          label={Settings.fields.person.additionalPositions?.label}
          positions={person.additionalPositions}
        />
      </div>

      {hasPosition && (
        <>
          <h4>Assigned counterparts</h4>
          <div className="preview-section">{renderCounterparts(position)}</div>
        </>
      )}

      <br />
      <h4>{Settings.fields.person.prevPositions?.label}</h4>
      <div className="preview-section">
        <PreviousPositions history={person.previousPositions} />
      </div>
    </div>
  )

  function renderCurrentPosition(position) {
    return (
      <div style={{ textAlign: "center" }}>
        <h4>
          <LinkTo
            modelType="Position"
            model={position}
            className="position-name"
          />{" "}
          (
          <LinkTo modelType="Organization" model={position.organization} />)
        </h4>
      </div>
    )
  }

  function renderCounterparts(position) {
    return (
      <>
        <Table striped hover responsive>
          <thead>
            <tr>
              <th>Name</th>
              <th>Position</th>
              <th>Organization</th>
            </tr>
          </thead>
          <tbody>
            {Position.map(position.associatedPositions, assocPos => (
              <tr key={assocPos.uuid}>
                <td>
                  {assocPos.person && (
                    <LinkTo modelType="Person" model={assocPos.person} />
                  )}
                </td>
                <td>
                  <LinkTo modelType="Position" model={assocPos} />
                </td>
                <td>
                  <LinkTo
                    modelType="Organization"
                    model={assocPos.organization}
                  />
                </td>
              </tr>
            ))}
          </tbody>
        </Table>
        {position.associatedPositions.length === 0 && (
          <em>{position.name} has no counterparts assigned</em>
        )}
      </>
    )
  }
  function renderPositionBlankSlate(person) {
    // when the person is not in a position, any superuser can assign them.

    if (Person.isEqual(currentUser, person)) {
      return (
        <em>
          You do not have a primary position assigned. Please contact your
          organization's superuser(s) to be assigned to one.
        </em>
      )
    } else {
      return (
        <div style={{ textAlign: "center" }}>
          <p className="not-assigned-to-position-message">
            <em>{Person.fullName(person)} is not assigned to a position.</em>
          </p>
        </div>
      )
    }
  }
}

export default PersonPreview
