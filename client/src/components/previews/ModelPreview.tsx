import { OBJECT_TYPE_TO_MODEL } from "components/Model"
import "./ModelPreview.css"
import PreviewComponentFactory from "./PreviewComponentFactory"

export function getPreviewComponent(modelType: string) {
  return (
    PreviewComponentFactory(modelType) ||
    PreviewComponentFactory(OBJECT_TYPE_TO_MODEL[modelType])
  )
}

interface ModelPreviewProps {
  modelType: string
}

const ModelPreview = ({ modelType, ...props }: ModelPreviewProps) => {
  const PreviewComponent = getPreviewComponent(modelType)
  if (!PreviewComponent) {
    return null
  }
  return <PreviewComponent {...props} className="model-preview" />
}

export default ModelPreview
