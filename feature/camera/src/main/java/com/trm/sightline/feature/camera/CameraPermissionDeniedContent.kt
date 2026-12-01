package com.trm.sightline.feature.camera

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.trm.sightline.core.resources.MR
import com.trm.sightline.core.resources.camera_access_denied
import com.trm.sightline.core.resources.grant_camera_permission
import com.trm.sightline.core.ui.localized

@Composable
fun CameraPermissionDeniedContent(
  onGrantPermissionClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      Icon(
        imageVector = Icons.Outlined.PhotoCamera,
        contentDescription = null,
        modifier = Modifier.weight(1f, fill = false).heightIn(max = 128.dp).aspectRatio(1f),
        tint = MaterialTheme.colorScheme.onBackground,
      )

      Text(
        text = MR.strings.camera_access_denied.localized(),
        style = MaterialTheme.typography.titleMediumEmphasized,
        textAlign = TextAlign.Center,
      )

      Spacer(modifier = Modifier.height(16.dp))

      Button(onClick = onGrantPermissionClick) {
        Text(MR.strings.grant_camera_permission.localized())
      }
    }
  }
}
