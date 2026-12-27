package app.charlist.data

import app.charlist.model.AppJson
import app.charlist.model.PresetDefinition
import app.charlist.resources.Res

suspend fun builtInV20(): PresetDefinition = AppJson.decodeFromString(Res.readBytes("files/v20-compact.json").decodeToString())
suspend fun builtInV20Pages(): PresetDefinition = AppJson.decodeFromString(Res.readBytes("files/v20-pages.json").decodeToString())
suspend fun builtInV20Legacy(): PresetDefinition = AppJson.decodeFromString(Res.readBytes("files/v20.json").decodeToString())
