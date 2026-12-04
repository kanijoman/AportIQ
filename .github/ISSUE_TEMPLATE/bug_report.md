---
name: Bug report
description: Reportar un comportamiento incorrecto
labels: bug
body:
  - type: textarea
    id: summary
    attributes:
      label: Descripción
      description: Qué ocurre y qué debería ocurrir.
    validations:
      required: true
  - type: textarea
    id: reproduction
    attributes:
      label: Pasos para reproducir
    validations:
      required: true
  - type: textarea
    id: context
    attributes:
      label: Datos y entorno
      description: No incluir credenciales, extractos ni saldos reales.
  - type: textarea
    id: impact
    attributes:
      label: Impacto financiero o de seguridad
      description: Indicar si afecta cálculos, permisos, riesgo, aprobación o ejecución.
