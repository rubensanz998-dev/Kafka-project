---
name: plan-codex
description: Flujo Claude + Codex para proyectos o cambios grandes - Claude interroga al usuario y escribe el plan, Codex intenta destrozarlo en bucle (máx. 5 rondas, solo lectura), el usuario firma, Claude ejecuta con explorer/architect/coder/reviewer, Codex revisa la implementación y Claude hace la segunda revisión final. Usar cuando el usuario pida un plan a partir de un prompt, con login, permisos, pagos, base de datos o migraciones, o escriba /plan-codex.
argument-hint: "<prompt del proyecto o cambio>"
---

# Flujo plan-codex

Todo en español hacia el usuario. Se aplica CONTEXT.md (convenciones e invariantes).

**Cuándo usarlo:** login, permisos, pagos, base de datos, migraciones, fases o secciones nuevas. **Saltárselo** en cambios pequeños que nadie va a mejorar (flujo normal explorer → coder → reviewer).

## Regla de oro: Codex no toca ni un archivo
El que critica no construye. Cada llamada a Codex lleva `-c sandbox_mode="read-only"` (también al retomar: `codex exec resume` no admite `--sandbox`). Después de cada ronda comprobar que la fecha de modificación del plan y `git status` no cambiaron por Codex (`stat -c %Y`); si cambió, parar y avisar al usuario.

## Acto 1 — Interrogatorio (Claude)
1. Interrogar al usuario sin piedad sobre el prompt: **una pregunta cada vez**, esperando su respuesta antes de la siguiente (AskUserQuestion o texto). En cada pregunta **proponer la mejor respuesta** para que solo tenga que corregir.
2. No preguntar lo que se puede ver en el código: mirarlo antes (explorer).
3. Cuando no queden huecos, escribir el plan en `.claude/planes/<slug>.md` (objetivo, alcance y fuera de alcance, archivos, fases con criterio de "listo", pruebas, riesgos, vuelta atrás) con una sección final `# Registro de revisión`. Si es complejo, apoyarse en architect para redactarlo.

## Acto 2 — Que Codex lo rompa (bucle, RONDAS = 5)
Prompt de cada ronda (en archivo del scratchpad, pasado por stdin con `-`):
"Lee .claude/planes/<slug>.md (y CONTEXT.md, el código que cite) e intenta destrozarlo. Sé escéptico y concreto: agujeros de seguridad, concurrencia, casos límite que faltan, conflictos de esquema, suposiciones sin comprobar, alternativas más simples. Responde en español. No muestres secretos (.env, claves, contraseñas, tokens). No edites archivos. Termina con una sola línea: `VEREDICTO: APROBADO` o `VEREDICTO: REVISAR`."

- **Ronda 1** (sesión nueva, guardar el id):
  `codex exec -c sandbox_mode="read-only" --skip-git-repo-check -C "D:/Proyectos/Kafka project" --json -o <scratch>/codex-r1.md - < <prompt> > <scratch>/codex-r1.jsonl`
  El id está en el evento `thread.started` del JSONL (`thread_id`).
- **Rondas 2 a 5**: retomar SIEMPRE la misma sesión, nunca una nueva:
  `codex exec resume -c sandbox_mode="read-only" --skip-git-repo-check -o <scratch>/codex-rN.md <id> - < <prompt-rN>`
  (prompt-rN: "He revisado el plan según tu crítica; vuelve a leerlo e intenta destrozarlo otra vez. Misma línea final de veredicto.")
- Timeout de Bash 600000. Si Codex falla o no está autenticado: parar y pedir al usuario `/codex:setup`.
- **Si vuelve REVISAR**, Claude arbitra y corrige el plan:
  - Incorpora lo bueno sin discutir por orgullo.
  - Rechaza lo malo con el motivo escrito.
  - Registra todo en el plan:
    ```markdown
    # Registro de revisión
    ## Ronda N — Codex
    (resumen de la crítica)
    ### Respuesta de Claude
    (aceptado / rechazado y por qué)
    ```
  Después, siguiente ronda.
- **Tope duro:** 5 rondas y se para, haya acuerdo o no. Un empate es más honesto que un sí de mentira: se presentan los puntos abiertos.

## Firma del usuario
Presentar el plan (resumen breve + ruta + último veredicto + puntos rechazados o abiertos). **Firma el usuario, no los modelos.** No ejecutar nada sin su "aprobado".

## Fase B — Ejecución (Claude)
Ejecutar el plan aprobado con el flujo habitual: explorer → architect (si complejo) → coder → reviewer, fase a fase.

## Fase C — Revisión de la implementación (Codex → Claude)
1. **Revisión de Codex:** misma regla de solo lectura, sesión nueva y como máximo 5 rondas. Codex revisa lo implementado contra el plan aprobado: archivos tocados (`git diff`) y pruebas hechas. Termina con la línea de VEREDICTO.
2. **Si devuelve REVISAR:**
   - El coder corrige.
   - El reviewer revisa la corrección.
   - Se retoma la misma sesión de Codex.
3. **Si devuelve APROBADO:** el `reviewer` hace la segunda revisión final, con contexto limpio, contra la petición original y el plan. Si devuelve CHANGES REQUIRED, se corrige y se vuelve al paso 1.
4. **Informe al usuario:**
   - Qué se hizo.
   - Veredictos de Codex y de Claude.
   - Pruebas hechas y lo que no se probó.
   - Pendientes.

   Commit y push solo si el usuario los ha pedido.
