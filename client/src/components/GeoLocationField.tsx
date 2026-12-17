import * as FieldHelper from "components/FieldHelper"
import GeoLocation, { GEO_LOCATION_DISPLAY_TYPE } from "components/GeoLocation"
import Leaflet from "components/Leaflet"
import { convertLatLngToMGRS, parseCoordinate } from "geoUtils"
import { Location } from "models"
import { useMemo } from "react"
import { Col, Row } from "react-bootstrap"
import utils from "utils"

interface GeoLocationFieldProps {
  name: string
  label: string
  formikProps: any
  editable?: boolean
  isCompact?: boolean
}

export const GeoLocationField = ({
  name,
  label,
  formikProps,
  editable = true,
  isCompact
}: GeoLocationFieldProps) => {
  const { values, setFieldTouched, setFieldValue } = formikProps

  const fieldValue = useMemo(
    () => Object.get(values, name) || {},
    [values, name]
  )

  const coordinates = useMemo(
    () => ({
      lat: fieldValue?.lat,
      lng: fieldValue?.lng,
      displayedCoordinate:
        fieldValue?.displayedCoordinate ||
        convertLatLngToMGRS(fieldValue?.lat, fieldValue?.lng)
    }),
    [fieldValue]
  )

  const labels = {
    [Location.LOCATION_FORMATS.LAT_LON]: `${label} (Lat/Lon)`,
    [Location.LOCATION_FORMATS.MGRS]: `${label} (MGRS)`
  }

  const markers = useMemo(() => {
    const marker = {}

    if (editable) {
      Object.assign(marker, {
        draggable: true,
        autoPan: true,
        onMove: (event, map) =>
          updateCoordinateFields(
            map.wrapLatLng(event.target.getLatLng()),
            name,
            setFieldTouched,
            setFieldValue
          )
      })
    }

    if (Location.hasCoordinates(coordinates)) {
      Object.assign(marker, {
        lat: Number(coordinates.lat),
        lng: Number(coordinates.lng)
      })
    }

    return [marker]
  }, [editable, coordinates, name, setFieldTouched, setFieldValue])

  const leafletProps = useMemo(() => {
    const props = {}

    if (editable) {
      Object.assign(props, {
        onMapClick: (event, map) =>
          updateCoordinateFields(
            map.wrapLatLng(event.latlng),
            name,
            setFieldTouched,
            setFieldValue
          ),
        onSelectAnetLocation: (loc: any) =>
          updateCoordinateFields(
            { lat: loc.lat, lng: loc.lng },
            name,
            setFieldTouched,
            setFieldValue
          )
      })
    }

    return props
  }, [editable, name, setFieldTouched, setFieldValue])

  return (
    <>
      {!isCompact ? (
        <GeoLocation
          name={name}
          labels={labels}
          coordinates={coordinates}
          displayType={GEO_LOCATION_DISPLAY_TYPE.FORM_FIELD}
          editable={editable}
          {...formikProps}
        />
      ) : (
        <FieldHelper.ReadonlyField
          field={{ name, value: fieldValue || null }}
          label={label}
          isCompact={isCompact}
          humanValue={<CompactGeoLocation coordinates={coordinates} />}
        />
      )}

      {!isCompact && (editable || Location.hasCoordinates(coordinates)) && (
        <Row style={{ marginTop: "-1rem" }}>
          <Col sm={2} />
          <Col sm={7}>
            <Leaflet markers={markers} mapId={name} {...leafletProps} />
          </Col>
        </Row>
      )}
    </>
  )
}

export const ReadonlyGeoLocationField = (
  props: Omit<GeoLocationFieldProps, "formikProps"> & {
    values: any
  }
) => {
  const { values, ...otherProps } = props

  return (
    <GeoLocationField
      {...otherProps}
      editable={false}
      formikProps={{ values }}
    />
  )
}

function updateCoordinateFields(latLng, name, setFieldTouched, setFieldValue) {
  const parsedLat = parseCoordinate(latLng.lat)
  const parsedLng = parseCoordinate(latLng.lng)
  const parsedMgrs = convertLatLngToMGRS(parsedLat, parsedLng)

  setFieldTouched(`${name}.lat`, false, false)
  setFieldTouched(`${name}.lng`, false, false)
  setFieldTouched(`${name}.displayedCoordinate`, false, false)
  setFieldValue(`${name}.lat`, parsedLat)
  setFieldValue(`${name}.lng`, parsedLng)
  setFieldValue(`${name}.displayedCoordinate`, parsedMgrs)
}

interface CompactGeoLocationProps {
  coordinates: object
}

const CompactGeoLocation = ({ coordinates }: CompactGeoLocationProps) => {
  const coords =
    `${utils.isNumeric(coordinates.lat) ? coordinates.lat : "?"}, ` +
    `${utils.isNumeric(coordinates.lng) ? coordinates.lng : "?"} - ` +
    `${coordinates.displayedCoordinate || "?"}`
  return <>{coords}</>
}
