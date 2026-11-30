package cn.heartdiary.m1.lab.ui

import androidx.compose.runtime.*
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogProperties

/** Keep editor state, photo launchers and persistence jobs composed while hiding
 * every separate private window under the installation-local privacy gate.
 * Package-local names intentionally cover the UI's Material/window star imports.
 */
internal val LocalPrivateUiVisible=staticCompositionLocalOf{true}
// Live reader of that same root decision for receipt acceptance after suspension.
internal val LocalPrivateUiVisibleNow=staticCompositionLocalOf<()->Boolean>{{true}}

@Composable internal fun Dialog(onDismissRequest:()->Unit,properties:DialogProperties=DialogProperties(),content:@Composable ()->Unit){
 if(LocalPrivateUiVisible.current)androidx.compose.ui.window.Dialog(onDismissRequest,properties,content)
}

@Composable internal fun AlertDialog(
 onDismissRequest:()->Unit,confirmButton:@Composable ()->Unit,modifier:Modifier=Modifier,
 dismissButton:(@Composable ()->Unit)?=null,icon:(@Composable ()->Unit)?=null,
 title:(@Composable ()->Unit)?=null,text:(@Composable ()->Unit)?=null,
 shape:Shape=AlertDialogDefaults.shape,containerColor:Color=AlertDialogDefaults.containerColor,
 iconContentColor:Color=AlertDialogDefaults.iconContentColor,titleContentColor:Color=AlertDialogDefaults.titleContentColor,
 textContentColor:Color=AlertDialogDefaults.textContentColor,tonalElevation:Dp=AlertDialogDefaults.TonalElevation,
 properties:DialogProperties=DialogProperties()
){
 if(LocalPrivateUiVisible.current)androidx.compose.material3.AlertDialog(onDismissRequest,confirmButton,modifier,dismissButton,icon,title,text,shape,containerColor,iconContentColor,titleContentColor,textContentColor,tonalElevation,properties)
}
