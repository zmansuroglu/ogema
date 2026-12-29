/**
 * Copyright 2011-2018 Fraunhofer-Gesellschaft zur Förderung der angewandten Wissenschaften e.V.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.ogema.model.familytree;

import org.ogema.core.model.ResourceList;
import org.ogema.core.model.simple.StringResource;
import org.ogema.model.prototypes.Data;

/**
 * Root resource of a family tree.
 * <p>
 * A family tree contains the persons and the relations between them. Relation
 * resources are intended to reference persons contained in {@link #persons()}.
 */
public interface FamilyTree extends Data {

	/**
	 * Optional description of the family tree.
	 */
	StringResource description();

	/**
	 * All persons belonging to this family tree.
	 */
	ResourceList<Person> persons();

	/**
	 * All parent-child relations in this family tree.
	 */
	ResourceList<ParentChildRelation> parentChildRelations();

	/**
	 * All partnerships and marriages in this family tree.
	 */
	ResourceList<Partnership> partnerships();

	/**
	 * Optional reference to the person from which the tree is displayed.
	 */
	Person rootPerson();
}
