import * as FieldHelper from "components/FieldHelper"
import { ReadonlyGeoLocationField } from "components/GeoLocationField"
import { Table } from "react-bootstrap"

interface MartFieldsProps {
  values: any
  isCompact?: boolean
}

const MartFields = ({ values, isCompact }: MartFieldsProps) => {
  if (!values) {
    return null
  }

  const attendees = values.martAttendees || []

  return (
    <>
      <FieldHelper.ReadonlyField
        field={{
          name: "martLocationName",
          value: values.martLocationName || null
        }}
        label="Location name"
        isCompact={isCompact}
      />

      <ReadonlyGeoLocationField
        name="martGridLocation"
        label="Grid location"
        values={values}
        isCompact={isCompact}
      />

      <FieldHelper.ReadonlyField
        field={{
          name: "martAttendees",
          value: attendees.length ? attendees : null
        }}
        label="Attendees"
        isCompact={isCompact}
        humanValue={
          attendees.length > 0 ? (
            <Table striped hover responsive className="mb-0">
              <thead>
                <tr>
                  <th>Name</th>
                  <th>Nationality</th>
                  <th>Rank</th>
                  <th>Role</th>
                </tr>
              </thead>
              <tbody>
                {attendees.map((attendee, index) => (
                  <tr key={index}>
                    <td>
                      {[attendee.givenName, attendee.familyName]
                        .filter(Boolean)
                        .join(" ")}
                    </td>
                    <td>{attendee.nationality || "-"}</td>
                    <td>{attendee.rank || "-"}</td>
                    <td>{attendee.role || "-"}</td>
                  </tr>
                ))}
              </tbody>
            </Table>
          ) : (
            "-"
          )
        }
      />
    </>
  )
}

export default MartFields
