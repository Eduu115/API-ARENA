---
title: La revisión con IA deja de puntuar
tags: [puntuacion, revision]
---

# La revisión con IA deja de puntuar

**Resumen:** desde hoy tu nota sale entera de los tests HTTP, sobre 1000. La revisión que antes sumaba hasta 200 puntos se queda, pero solo como consejos: te dice qué mejorar y no toca tu nota.

## Qué cambia

- **La nota es 100 % técnica.** Los tests contra tu API en ejecución reparten los 1000 puntos con las mismas proporciones de antes:
  - Corrección funcional: **375** (antes 300)
  - Rendimiento: **375** (antes 300)
  - Diseño REST: **250** (antes 200)
- **Una entrega perfecta ya puede sacar 1000.** Antes, con la revisión automática, el techo real rondaba los 956.
- **La revisión ahora son consejos.** Después de cada entrega verás un panel de *Consejos* con un resumen, lo que has hecho bien y por dónde empezar a mejorar. No lleva nota.
- **Profesores:** la nota manual usa los mismos topes (375 / 375 / 250) y desaparece el campo de nota de IA.

## Qué significa para ti

- **XP y ELO se calculan igual que antes**, a partir de tu nota sobre 1000. Como ahora es más fácil llegar a lo más alto, una entrega muy buena rinde un poco más.
- **Tus entregas anteriores conservan su nota.** No hemos recalculado nada. Si quieres comparar con la nueva escala, vuelve a enviar.
- **Los consejos no cuentan para nada**, ni para el ranking ni para las rachas. Léelos o ignóralos, tú decides.

## Por qué

La revisión que puntuaba no era justa.

No leía tu código. Buscaba palabras sueltas en los registros de la entrega y quitaba puntos por encontrarlas. Si un reto te pedía devolver `{"error": "Not found"}` y lo hacías bien, aparecía la palabra *error* y perdías unos 44 puntos. Si un test no se llamaba de una forma concreta, te recomendaba "añadir validación" aunque la tuvieras. Además, contaba dos veces lo que los tests ya medían: un test fallido bajaba tu corrección y luego, otra vez, tu revisión.

En una plataforma donde compites por un ranking, una nota que no depende de lo que has hecho no tiene sitio. Así que la hemos sacado de la nota.

Los consejos de ahora salen de los resultados reales de tus tests (cuáles no han pasado y en qué pilar te has quedado corto), no de buscar palabras en un texto.

## Y la IA

La idea de una revisión de código con IA sigue en pie, pero bien hecha: que lea tu código de verdad y te dé feedback útil. Cuando llegue, lo más probable es que sea como consejo y no como nota. Un modelo de lenguaje puede equivocarse, y su error no debería costarle a nadie un puesto en el ranking.
