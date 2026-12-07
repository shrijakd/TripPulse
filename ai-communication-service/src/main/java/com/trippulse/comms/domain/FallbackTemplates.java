package com.trippulse.comms.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Deterministic messages, used whenever the LLM is off, down, slow, or writes something a
 * guardrail rejects. Plain and a little stiff, but always correct: every value is copied from the
 * fact sheet in the same format the sheet uses, so a template message passes the same guardrails
 * an LLM message must pass (a test checks this for every status and language).
 *
 * <p>Customer text comes in the five languages the booking system uses (en, es, de, fr, it); any
 * other language falls back to English. The agent summary is always English.
 */
public final class FallbackTemplates {

    /** One language's wording. {first}, {booking}, {phrase}, {from}, {until} are filled in. */
    private record Texts(
            Map<OutcomeStatus, String> subjects,
            String greeting,
            String intro,
            Map<String, String> disruptions,
            Map<String, String> itemTypes,
            String rebookedLead,
            String newItemLine,
            String confirmation,
            String cancelledLine,
            String rebookedTail,
            Map<OutcomeStatus, String> statusText,
            String closing) {
    }

    private static final Map<String, Texts> TEXTS = Map.of(
            "en", new Texts(
                    Map.of(OutcomeStatus.REBOOKED, "Your trip {booking} has been updated",
                            OutcomeStatus.ROLLED_BACK, "Update on your trip {booking}",
                            OutcomeStatus.MANUAL_REVIEW, "We are reviewing your trip {booking}",
                            OutcomeStatus.REJECTED, "Update on your trip {booking}",
                            OutcomeStatus.NO_ACTION_NEEDED, "Your trip {booking} is not affected"),
                    "Dear {first},",
                    "Your trip is affected by {phrase} from {from} until {until}.",
                    Map.of("FLIGHT_DELAY", "a flight delay", "FLIGHT_CANCELLATION", "a flight cancellation",
                            "SEVERE_WEATHER", "severe weather", "AIRPORT_CLOSURE", "an airport closure",
                            "SUPPLIER_CLOSURE", "a supplier closure", "UNKNOWN", "a disruption"),
                    Map.of("FLIGHT", "Flight", "HOTEL", "Hotel", "TOUR", "Tour", "GUIDE", "Guide",
                            "COACH", "Coach", "UNKNOWN", "Service"),
                    "To keep your trip on track, we have made these changes, all confirmed with the suppliers:",
                    "- {type}: {name}, {start} to {end}",
                    " (confirmation {ref})",
                    "- {type}: {name} is cancelled.",
                    "Everything else in your booking stays as it was.",
                    Map.of(OutcomeStatus.ROLLED_BACK, "We tried to rearrange the affected parts of your trip but could "
                                    + "not confirm every change, so we have kept your original bookings exactly as they "
                                    + "were. A travel agent will contact you about the next steps.",
                            OutcomeStatus.MANUAL_REVIEW, "We could not finish rearranging your trip automatically, so a "
                                    + "travel agent is now looking at your booking personally and will contact you. "
                                    + "Until then, nothing new is confirmed.",
                            OutcomeStatus.REJECTED, "After reviewing the options, our travel team decided to keep your "
                                    + "original arrangements unchanged. A travel agent will contact you if anything else "
                                    + "is needed.",
                            OutcomeStatus.NO_ACTION_NEEDED, "We checked your booking and nothing needs to change."),
                    "If you have any questions, simply reply to this message.\n\nKind regards,\nYour TripPulse travel team"),
            "es", new Texts(
                    Map.of(OutcomeStatus.REBOOKED, "Su viaje {booking} se ha actualizado",
                            OutcomeStatus.ROLLED_BACK, "Novedades sobre su viaje {booking}",
                            OutcomeStatus.MANUAL_REVIEW, "Estamos revisando su viaje {booking}",
                            OutcomeStatus.REJECTED, "Novedades sobre su viaje {booking}",
                            OutcomeStatus.NO_ACTION_NEEDED, "Su viaje {booking} no se ve afectado"),
                    "Estimado/a {first}:",
                    "Su viaje se ve afectado por {phrase} desde el {from} hasta el {until}.",
                    Map.of("FLIGHT_DELAY", "un retraso de vuelo", "FLIGHT_CANCELLATION", "la cancelación de un vuelo",
                            "SEVERE_WEATHER", "el mal tiempo", "AIRPORT_CLOSURE", "el cierre de un aeropuerto",
                            "SUPPLIER_CLOSURE", "el cierre de un proveedor", "UNKNOWN", "una incidencia"),
                    Map.of("FLIGHT", "Vuelo", "HOTEL", "Hotel", "TOUR", "Excursión", "GUIDE", "Guía",
                            "COACH", "Autocar", "UNKNOWN", "Servicio"),
                    "Para que su viaje siga adelante, hemos realizado estos cambios, todos confirmados con los proveedores:",
                    "- {type}: {name}, del {start} al {end}",
                    " (confirmación {ref})",
                    "- {type}: {name} queda cancelado.",
                    "El resto de su reserva no cambia.",
                    Map.of(OutcomeStatus.ROLLED_BACK, "Intentamos reorganizar las partes afectadas de su viaje, pero no "
                                    + "pudimos confirmar todos los cambios, así que mantenemos sus reservas originales tal "
                                    + "como estaban. Un agente de viajes se pondrá en contacto con usted para los próximos pasos.",
                            OutcomeStatus.MANUAL_REVIEW, "No pudimos terminar de reorganizar su viaje de forma automática, "
                                    + "así que un agente de viajes está revisando su reserva personalmente y se pondrá en "
                                    + "contacto con usted. Hasta entonces, no hay nada nuevo confirmado.",
                            OutcomeStatus.REJECTED, "Tras revisar las opciones, nuestro equipo decidió mantener sus servicios "
                                    + "originales sin cambios. Un agente de viajes se pondrá en contacto con usted si hace "
                                    + "falta algo más.",
                            OutcomeStatus.NO_ACTION_NEEDED, "Hemos revisado su reserva y no es necesario hacer nada."),
                    "Si tiene alguna pregunta, responda a este mensaje.\n\nUn saludo,\nEl equipo de viajes de TripPulse"),
            "de", new Texts(
                    Map.of(OutcomeStatus.REBOOKED, "Ihre Reise {booking} wurde aktualisiert",
                            OutcomeStatus.ROLLED_BACK, "Neuigkeiten zu Ihrer Reise {booking}",
                            OutcomeStatus.MANUAL_REVIEW, "Wir prüfen Ihre Reise {booking}",
                            OutcomeStatus.REJECTED, "Neuigkeiten zu Ihrer Reise {booking}",
                            OutcomeStatus.NO_ACTION_NEEDED, "Ihre Reise {booking} ist nicht betroffen"),
                    "Guten Tag {first},",
                    "Ihre Reise ist von {phrase} betroffen, vom {from} bis {until}.",
                    Map.of("FLIGHT_DELAY", "einer Flugverspätung", "FLIGHT_CANCELLATION", "einer Flugannullierung",
                            "SEVERE_WEATHER", "einem Unwetter", "AIRPORT_CLOSURE", "einer Flughafenschließung",
                            "SUPPLIER_CLOSURE", "der Schließung eines Anbieters", "UNKNOWN", "einer Störung"),
                    Map.of("FLIGHT", "Flug", "HOTEL", "Hotel", "TOUR", "Tour", "GUIDE", "Reiseleitung",
                            "COACH", "Bus", "UNKNOWN", "Leistung"),
                    "Damit Ihre Reise weitergehen kann, haben wir folgende Änderungen vorgenommen, alle von den Anbietern bestätigt:",
                    "- {type}: {name}, vom {start} bis {end}",
                    " (Bestätigung {ref})",
                    "- {type}: {name} entfällt.",
                    "Alles andere in Ihrer Buchung bleibt unverändert.",
                    Map.of(OutcomeStatus.ROLLED_BACK, "Wir haben versucht, die betroffenen Teile Ihrer Reise neu zu "
                                    + "organisieren, konnten aber nicht alle Änderungen bestätigen. Deshalb bleiben Ihre "
                                    + "ursprünglichen Buchungen genau so, wie sie waren. Ein Reiseberater meldet sich bei "
                                    + "Ihnen zum weiteren Vorgehen.",
                            OutcomeStatus.MANUAL_REVIEW, "Wir konnten Ihre Reise nicht automatisch neu organisieren. Ein "
                                    + "Reiseberater prüft Ihre Buchung jetzt persönlich und meldet sich bei Ihnen. Bis dahin "
                                    + "ist nichts Neues bestätigt.",
                            OutcomeStatus.REJECTED, "Nach Prüfung der Möglichkeiten hat unser Reiseteam entschieden, Ihre "
                                    + "ursprünglichen Leistungen unverändert beizubehalten. Wir melden uns bei Ihnen, falls "
                                    + "noch etwas nötig ist.",
                            OutcomeStatus.NO_ACTION_NEEDED, "Wir haben Ihre Buchung geprüft, es ist nichts zu tun."),
                    "Bei Fragen antworten Sie einfach auf diese Nachricht.\n\nMit freundlichen Grüßen\nIhr TripPulse-Reiseteam"),
            "fr", new Texts(
                    Map.of(OutcomeStatus.REBOOKED, "Votre voyage {booking} a été mis à jour",
                            OutcomeStatus.ROLLED_BACK, "Des nouvelles de votre voyage {booking}",
                            OutcomeStatus.MANUAL_REVIEW, "Nous examinons votre voyage {booking}",
                            OutcomeStatus.REJECTED, "Des nouvelles de votre voyage {booking}",
                            OutcomeStatus.NO_ACTION_NEEDED, "Votre voyage {booking} n'est pas concerné"),
                    "Bonjour {first},",
                    "Votre voyage est concerné par {phrase}, du {from} au {until}.",
                    Map.of("FLIGHT_DELAY", "un retard de vol", "FLIGHT_CANCELLATION", "l'annulation d'un vol",
                            "SEVERE_WEATHER", "des intempéries", "AIRPORT_CLOSURE", "la fermeture d'un aéroport",
                            "SUPPLIER_CLOSURE", "la fermeture d'un prestataire", "UNKNOWN", "une perturbation"),
                    Map.of("FLIGHT", "Vol", "HOTEL", "Hôtel", "TOUR", "Excursion", "GUIDE", "Guide",
                            "COACH", "Autocar", "UNKNOWN", "Prestation"),
                    "Pour que votre voyage se poursuive, nous avons effectué les changements suivants, tous confirmés par les prestataires :",
                    "- {type} : {name}, du {start} au {end}",
                    " (confirmation {ref})",
                    "- {type} : {name} est annulé.",
                    "Le reste de votre réservation ne change pas.",
                    Map.of(OutcomeStatus.ROLLED_BACK, "Nous avons essayé de réorganiser les parties concernées de votre "
                                    + "voyage, mais nous n'avons pas pu confirmer tous les changements. Vos réservations "
                                    + "d'origine restent donc exactement comme elles étaient. Un conseiller voyage vous "
                                    + "contactera pour la suite.",
                            OutcomeStatus.MANUAL_REVIEW, "Nous n'avons pas pu terminer automatiquement la réorganisation de "
                                    + "votre voyage. Un conseiller voyage examine maintenant votre réservation personnellement "
                                    + "et vous contactera. D'ici là, rien de nouveau n'est confirmé.",
                            OutcomeStatus.REJECTED, "Après examen des options, notre équipe a décidé de conserver vos "
                                    + "prestations d'origine sans changement. Un conseiller voyage vous contactera si nécessaire.",
                            OutcomeStatus.NO_ACTION_NEEDED, "Nous avons vérifié votre réservation : rien ne doit changer."),
                    "Pour toute question, répondez simplement à ce message.\n\nCordialement,\nL'équipe voyages TripPulse"),
            "it", new Texts(
                    Map.of(OutcomeStatus.REBOOKED, "Il suo viaggio {booking} è stato aggiornato",
                            OutcomeStatus.ROLLED_BACK, "Aggiornamento sul suo viaggio {booking}",
                            OutcomeStatus.MANUAL_REVIEW, "Stiamo verificando il suo viaggio {booking}",
                            OutcomeStatus.REJECTED, "Aggiornamento sul suo viaggio {booking}",
                            OutcomeStatus.NO_ACTION_NEEDED, "Il suo viaggio {booking} non è interessato"),
                    "Gentile {first},",
                    "Abbiamo registrato {phrase} che riguarda il suo viaggio dal {from} al {until}.",
                    Map.of("FLIGHT_DELAY", "un ritardo del volo", "FLIGHT_CANCELLATION", "la cancellazione di un volo",
                            "SEVERE_WEATHER", "un'allerta meteo", "AIRPORT_CLOSURE", "la chiusura di un aeroporto",
                            "SUPPLIER_CLOSURE", "la chiusura di un fornitore", "UNKNOWN", "un disservizio"),
                    Map.of("FLIGHT", "Volo", "HOTEL", "Hotel", "TOUR", "Escursione", "GUIDE", "Guida",
                            "COACH", "Pullman", "UNKNOWN", "Servizio"),
                    "Per far proseguire il suo viaggio abbiamo apportato le seguenti modifiche, tutte confermate dai fornitori:",
                    "- {type}: {name}, dal {start} al {end}",
                    " (conferma {ref})",
                    "- {type}: {name} è cancellato.",
                    "Il resto della prenotazione non cambia.",
                    Map.of(OutcomeStatus.ROLLED_BACK, "Abbiamo provato a riorganizzare le parti interessate del suo "
                                    + "viaggio, ma non è stato possibile confermare tutte le modifiche. Le sue prenotazioni "
                                    + "originali restano quindi esattamente come erano. Un consulente di viaggio la "
                                    + "contatterà per i prossimi passi.",
                            OutcomeStatus.MANUAL_REVIEW, "Non siamo riusciti a completare automaticamente la "
                                    + "riorganizzazione del suo viaggio. Un consulente di viaggio sta esaminando "
                                    + "personalmente la sua prenotazione e la contatterà. Fino ad allora, non c'è nulla di "
                                    + "nuovo confermato.",
                            OutcomeStatus.REJECTED, "Dopo aver valutato le opzioni, il nostro team ha deciso di mantenere "
                                    + "invariati i servizi originali. Un consulente di viaggio la contatterà se servirà altro.",
                            OutcomeStatus.NO_ACTION_NEEDED, "Abbiamo verificato la sua prenotazione: non serve alcuna modifica."),
                    "Per qualsiasi domanda, risponda semplicemente a questo messaggio.\n\nCordiali saluti,\nIl team viaggi di TripPulse"));

    private FallbackTemplates() {
    }

    /** The languages with a native template. Others are written in English. */
    public static boolean supports(String primaryLanguage) {
        return TEXTS.containsKey(primaryLanguage);
    }

    /** The language a template for this customer is actually written in. */
    public static String languageFor(Customer customer) {
        return supports(customer.primaryLanguage()) ? customer.primaryLanguage() : "en";
    }

    public static Draft render(FactSheet sheet) {
        OutcomeFacts f = sheet.facts();
        Texts t = TEXTS.get(languageFor(f.customer()));

        String subject = t.subjects().get(f.status()).replace("{booking}", f.bookingId());

        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(t.greeting().replace("{first}", f.customer().firstName()));
        paragraphs.add(t.intro()
                .replace("{phrase}", t.disruptions().getOrDefault(f.disruptionType(), t.disruptions().get("UNKNOWN")))
                .replace("{from}", FactSheet.time(f.disruptionWindow().start()))
                .replace("{until}", FactSheet.time(f.disruptionWindow().end())));
        if (f.status() == OutcomeStatus.REBOOKED) {
            StringBuilder changes = new StringBuilder(t.rebookedLead());
            for (ItemChange c : f.newArrangements()) {
                changes.append('\n').append(t.newItemLine()
                        .replace("{type}", itemType(t, c))
                        .replace("{name}", c.newName())
                        .replace("{start}", FactSheet.time(c.newWindow().start()))
                        .replace("{end}", FactSheet.time(c.newWindow().end())));
                if (c.newReference() != null) {
                    changes.append(t.confirmation().replace("{ref}", c.newReference()));
                }
            }
            for (ItemChange c : f.cancelledItems()) {
                changes.append('\n').append(t.cancelledLine()
                        .replace("{type}", itemType(t, c))
                        .replace("{name}", c.originalName()));
            }
            paragraphs.add(changes.toString());
            paragraphs.add(t.rebookedTail());
        } else {
            paragraphs.add(t.statusText().get(f.status()));
        }
        paragraphs.add(t.closing());

        return new Draft(subject, String.join("\n\n", paragraphs),
                agentHeadline(f), agentSummary(sheet), recommendedActions(f));
    }

    private static String itemType(Texts t, ItemChange c) {
        return t.itemTypes().getOrDefault(c.itemType(), t.itemTypes().get("UNKNOWN"));
    }

    static String agentHeadline(OutcomeFacts f) {
        return f.status() + ": booking " + f.bookingId() + ", " + FactSheet.humanize(f.disruptionType())
                + " (" + FactSheet.humanize(f.severityBand()) + " severity)";
    }

    static String agentSummary(FactSheet sheet) {
        OutcomeFacts f = sheet.facts();
        String disruption = FactSheet.humanize(f.disruptionType()) + " affecting " + f.disruptionScopeKey();
        String step = f.failedStep() == null ? "an unknown step" : f.failedStep();
        String reason = FactSheet.sanitisedFailureReason(f);
        String because = reason == null ? "" : " Reason: " + reason;
        return switch (f.status()) {
            case REBOOKED -> {
                StringBuilder s = new StringBuilder("Rebooked after a " + disruption + ".");
                if (!f.newArrangements().isEmpty()) {
                    s.append(" Confirmed with suppliers: ").append(String.join(", ",
                            f.newArrangements().stream().map(c -> c.newName() + " (" + FactSheet.humanize(c.itemType()) + ")")
                                    .toList())).append('.');
                }
                if (!f.cancelledItems().isEmpty()) {
                    s.append(" Cancelled without a replacement: ").append(String.join(", ",
                            f.cancelledItems().stream().map(ItemChange::originalName).toList())).append('.');
                }
                yield s.toString();
            }
            case ROLLED_BACK -> "Rebooking after a " + disruption + " failed at " + step + " and was rolled back: "
                    + "every hold was released and the original reservations are unchanged." + because;
            case MANUAL_REVIEW -> "Rebooking after a " + disruption + " failed at " + step + " and could not be fully "
                    + "undone. The state of the original reservations must be checked with the suppliers." + because;
            case REJECTED -> "An agent rejected the rebooking plan for a " + disruption + "; the original arrangements "
                    + "were kept.";
            case NO_ACTION_NEEDED -> "No change was needed after a " + disruption + ".";
        };
    }

    static List<String> recommendedActions(OutcomeFacts f) {
        List<String> actions = new ArrayList<>();
        switch (f.status()) {
            case REBOOKED -> {
                actions.add("Check that the customer received the new confirmation references.");
                if (!f.cancelledItems().isEmpty()) {
                    actions.add("Discuss the cancelled items with the customer.");
                }
            }
            case ROLLED_BACK -> {
                actions.add("Contact the customer and offer alternatives manually.");
                actions.add("Check supplier availability for the step that failed"
                        + (f.failedStep() == null ? "." : " (" + f.failedStep() + ")."));
            }
            case MANUAL_REVIEW -> {
                actions.add("Check the status of each original reservation with its supplier before contacting the customer.");
                actions.add("Rebook or restore the affected items manually.");
                actions.add("Contact the customer once the bookings are consistent.");
            }
            case REJECTED -> actions.add("Confirm with the customer that the original arrangements still work for them.");
            case NO_ACTION_NEEDED -> {
            }
        }
        return actions;
    }
}
