---
name: Feature request
description: Proponer una mejora o capacidad
labels: enhancement
body:
  - type: textarea
    id: problem
    attributes:
      label: Problema o necesidad
    validations:
      required: true
  - type: textarea
    id: proposal
    attributes:
      label: Propuesta
    validations:
      required: true
  - type: textarea
    id: acceptance
    attributes:
      label: Criterios de aceptación
    validations:
      required: true
  - type: dropdown
    id: area
    attributes:
      label: Área
      options:
        - Datos
        - Carteras y ledger
        - Estrategias
        - Riesgo y seguridad
        - Backtesting
        - Ejecución y brokers
        - Informes
        - Infraestructura
