package cn.heartdiary.m1.lab.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.*
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.*
import org.json.*

@Composable internal fun ColumnScope.TrashScreen(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,onRestore:(PageCommand)->Unit){EntryCollection(repo,p,s,act,onRestore)}
