package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp

/** Keep Android's composing value and selection while the form tracks its visible text. */
@Composable internal fun rememberDraftTextField(
    stored: String,
    onChange: (String) -> Unit,
): Pair<TextFieldValue, (TextFieldValue) -> Unit> {
    var input by remember { mutableStateOf(TextFieldValue(stored)) }
    val displayed = if (input.composition == null && input.text != stored) input.copy(text = stored) else input
    return displayed to { next ->
        input = next
        if (next.text != stored) onChange(next.text)
    }
}

/** Source-style external labels, using native editable text and the existing date picker. */
@Composable internal fun SitesFeatureTextField(
    value:String,onChange:(String)->Unit,label:String,tag:String,enabled:Boolean=true,
    placeholder:String="",multiline:Boolean=false,isError:Boolean=false,minimumLines:Int=if(multiline)3 else 1,
    keyboardOptions:KeyboardOptions=KeyboardOptions.Default,accessibilityLabel:String=label,
) {
    val interaction=remember{MutableInteractionSource()}
    val focused by interaction.collectIsFocusedAsState()
    val (input, editInput)=rememberDraftTextField(value,onChange)
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        if(label.isNotBlank())Text(label,style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
        BasicTextField(input,editInput,enabled=enabled,singleLine=!multiline,minLines=minimumLines,
            textStyle=MaterialTheme.typography.bodyLarge.copy(color=DiaryInk),cursorBrush=SolidColor(DiaryRose),
            keyboardOptions=keyboardOptions,interactionSource=interaction,
            modifier=Modifier.fillMaxWidth().heightIn(min=if(multiline)if(minimumLines<=2)64.dp else 112.dp else 48.dp)
                .background(DiaryWhite,RoundedCornerShape(12.dp))
                .border(BorderStroke(1.dp,if(isError||focused)DiaryRose else DiaryLine),RoundedCornerShape(12.dp))
                .padding(horizontal=12.dp,vertical=12.dp).testTag(tag).semantics{contentDescription=accessibilityLabel},
            decorationBox={inner->Box(Modifier.fillMaxWidth()){
                if(input.text.isEmpty()&&placeholder.isNotEmpty())Text(placeholder,style=MaterialTheme.typography.bodyLarge,color=DiaryMeta)
                inner()
            }})
    }
}

@Composable internal fun SitesFeatureDateField(
    value:String,onChange:(String)->Unit,label:String,tag:String,enabled:Boolean=true,
    precision:String="day",nullable:Boolean=false,emptyLabel:String="",displayValue:String=value,
) {
    ChoiceDateField(value,onChange,label,tag,enabled,precision,nullable,emptyLabel,fieldContent={open->
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(label.isNotBlank())Text(label,style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
            Surface(onClick=open,enabled=enabled,shape=RoundedCornerShape(12.dp),color=DiaryWhite,
                tonalElevation=0.dp,border=BorderStroke(1.dp,DiaryLine),
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag(tag)
                    .semantics{contentDescription=label}) {
                Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(displayValue.ifBlank{emptyLabel},modifier=Modifier.weight(1f),
                        style=MaterialTheme.typography.bodyLarge,color=if(value.isBlank())DiaryMeta else DiaryInk)
                    DiaryIcon("down",size=16.dp,tint=DiaryMeta)
                }
            }
        }
    })
}
