package com.yamstack.viim.ui.assistance

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.ui.design.ViimCard
import com.yamstack.viim.ui.design.ViimColors

/** Miroir d'`AccidentGuideView.swift` : guide hors ligne, aucune collecte. */
private val guideSteps = listOf(
    "Protéger" to listOf(
        "Arrêtez-vous sans gêner, allumez les feux de détresse.",
        "Éloignez-vous de la circulation ; à moto, gardez votre casque si vous êtes blessé.",
        "Coupez le moteur. Ne fumez pas près des véhicules."),
    "Alerter" to listOf(
        "En cas de blessé, appelez les secours avec les numéros de l'écran Assistance.",
        "Dites où vous êtes, combien de blessés, s'ils respirent et parlent.",
        "Restez joignable : ne raccrochez pas le premier."),
    "Secourir" to listOf(
        "Ne déplacez pas un blessé, sauf danger immédiat (feu, circulation).",
        "Ne retirez pas le casque d'un motocycliste blessé.",
        "Parlez-lui, couvrez-le, restez près de lui jusqu'à l'arrivée des secours."),
    "Noter" to listOf(
        "Prenez en photo les véhicules, les plaques et la position sur la route.",
        "Notez le nom, le téléphone et l'assurance de l'autre conducteur, et les témoins.",
        "Ces informations restent sur votre téléphone : Viim ne les collecte pas."),
    "Déclarer" to listOf(
        "Suivez la procédure officielle de votre pays (police, gendarmerie ou constat de votre assureur).",
        "Prévenez votre assureur rapidement, dans le délai prévu par votre contrat.")
)

@Composable
fun AccidentGuideContent() {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ViimColors.indigo.copy(alpha = 0.07f)).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(Icons.Default.Info, null, tint = ViimColors.indigo)
        Text("Ce guide fonctionne sans Internet. Il ne remplace ni les secours ni un formulaire officiel.", fontSize = 13.sp, color = ViimColors.text)
    }
    guideSteps.forEachIndexed { index, (title, lines) ->
        ViimCard {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(38.dp).clip(CircleShape).background(ViimColors.laterite.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Text("${index + 1}", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, color = ViimColors.laterite)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, fontWeight = FontWeight.Bold, color = ViimColors.text)
                    lines.forEach { Text(it, fontSize = 13.sp, color = ViimColors.muted) }
                }
            }
        }
    }
    Text(
        "Gestes généraux de premiers secours (Protéger, Alerter, Secourir). La procédure de déclaration dépend de votre pays : en cas de doute, demandez à la police, à la gendarmerie ou à votre assureur.",
        fontSize = 11.sp, color = ViimColors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
    )
}
