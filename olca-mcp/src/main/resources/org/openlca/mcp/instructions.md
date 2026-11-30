This server gives access to an openLCA database for life cycle assessment (LCA) modelling. Data sets are read and written in the openLCA JSON-LD format (olca-schema, see https://greendelta.github.io/olca-schema). Each data set has a @type (e.g. Process, Flow, FlowProperty, UnitGroup, Location, ProductSystem, ImpactMethod) and an @id (UUID). References to other data sets are objects with @type and @id.

Typical workflow to create a model:

1. Search existing data with search_data before creating anything; reuse existing flows, flow properties, unit groups, and locations.
2. If needed, inspect a similar existing data set with get_data and use it as a template.
3. Create missing flows and processes with save_data. A process has exchanges (inputs and outputs) that reference flows; set isQuantitativeReference=true on the reference product output and give each exchange an amount, a unit, and a flow property.
4. Use get_providers to find providers for product inputs and set them as defaultProvider of the input exchanges.
5. Create a product system for the reference process with create_product_system.

Elementary flows (emissions, resources) usually exist already in the database; search for them instead of creating new ones.

Calculating results:

1. Find the product system and an impact assessment method (search_data with type ProductSystem and ImpactMethod).
2. Calculate it with calculate; this returns a resultId and the total impact results.
3. Use get_result_overview with the resultId for normalized and weighted results, costs, and the inventory flows with the largest amounts.
4. Analyse hotspots with get_contributions (which processes, emissions, or locations contribute most to an impact category) and get_upstream_tree (how the result propagates through the supply chain; expand nodes step by step with their path).
5. Results use memory on the server: call dispose_result when you no longer need a result. Use list_results to see the open results.
